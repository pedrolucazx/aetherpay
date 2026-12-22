package dev.pedrolucazx.aetherpay.accounting;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mysql.MySQLContainer;

import dev.pedrolucazx.aetherpay.accounting.domain.Account;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountStatus;
import dev.pedrolucazx.aetherpay.accounting.domain.Balance;
import dev.pedrolucazx.aetherpay.accounting.domain.SystemCode;
import dev.pedrolucazx.aetherpay.accounting.repository.AccountMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.BalanceMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.LedgerMapper;
import dev.pedrolucazx.aetherpay.accounting.service.EntryType;
import dev.pedrolucazx.aetherpay.accounting.service.OperationType;
import dev.pedrolucazx.aetherpay.accounting.service.PostingCommand;
import dev.pedrolucazx.aetherpay.accounting.service.PostingService;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class MySqlIntegrationIT {
	static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.0")
			.withDatabaseName("aetherpay_init")
			.withUsername("aetherpay")
			.withPassword("aetherpay")
			.withCommand("--innodb-lock-wait-timeout=3",
					"--character-set-server=utf8mb4",
					"--collation-server=utf8mb4_bin",
					"--default-time-zone=-03:00",
					"--log-bin-trust-function-creators=1");

	static {
		MYSQL.start();
	}

	private static final AtomicLong ACCOUNT_SEQ = new AtomicLong();

	@Autowired protected AccountMapper accountMapper;
	@Autowired protected BalanceMapper balanceMapper;
	@Autowired protected LedgerMapper ledgerMapper;
	@Autowired private DataSource baseDataSource;
	@Autowired private PostingService basePostingService;

	@BeforeEach
	void seedTransactionOne() throws Exception {
		long sourceId = systemAccountId(SystemCode.PIX_CLEARING);
		long targetId = systemAccountId(SystemCode.ACQUIRER_CLEARING);
		try (Connection connection = baseDataSource.getConnection()) {
			try (Statement st = connection.createStatement();
					ResultSet rs = st.executeQuery("SELECT 1 FROM transactions WHERE id = 1")) {
				if (rs.next()) {
					return;
				}
			}
			try (PreparedStatement ps = connection.prepareStatement(
					"INSERT INTO transactions (id, transaction_uuid, idempotency_key, source_account_id, "
							+ "target_account_id, payment_method, installments, status, amount_cents, "
							+ "captured_amount_cents) VALUES (1, ?, ?, ?, ?, 'DEBIT_CARD', 1, 'CAPTURED', 100, 100)")) {
				ps.setString(1, "tx-seed-1");
				ps.setString(2, "seed-key-1");
				ps.setLong(3, sourceId);
				ps.setLong(4, targetId);
				ps.executeUpdate();
			}
		}
	}

	@DynamicPropertySource
	static void datasource(DynamicPropertyRegistry registry) {
		String db = "it_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
		createDatabase(db);
		String url = MYSQL.getJdbcUrl().replace("/" + MYSQL.getDatabaseName(), "/" + db);
		registry.add("spring.datasource.url", () -> url);
		registry.add("spring.datasource.username", () -> "root");
		registry.add("spring.datasource.password", MYSQL::getPassword);
		registry.add("spring.datasource.driver-class-name", MYSQL::getDriverClassName);
	}

	private static void createDatabase(String db) {
		try (Connection connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
				Statement statement = connection.createStatement()) {
			statement.execute("CREATE DATABASE " + db + " CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
		} catch (Exception ex) {
			throw new IllegalStateException("Não foi possível criar o banco de teste " + db, ex);
		}
	}

	protected long newAccount(AccountKind kind) {
		if (kind == AccountKind.CREDIT_CARD) {
			return newAccount(kind, 100000L, 10, 20);
		}
		return newAccount(kind, null, null, null);
	}

	protected long newAccount(AccountKind kind, Long creditLimitCents, Integer closingDay, Integer dueDay) {
		String externalId = nextExternalId();
		Account account = Account.open(externalId, "owner-" + externalId, kind, creditLimitCents, closingDay, dueDay);
		accountMapper.insert(account);
		return insertBalance(accountMapper.findByExternalId(externalId), kind, creditLimitCents);
	}

	protected long newAccountWithStatus(AccountKind kind, AccountStatus status) {
		return newAccountWithStatus(kind, status,
				kind == AccountKind.CREDIT_CARD ? 100000L : null,
				kind == AccountKind.CREDIT_CARD ? 10 : null,
				kind == AccountKind.CREDIT_CARD ? 20 : null);
	}

	protected long newAccountWithStatus(AccountKind kind, AccountStatus status,
			Long creditLimitCents, Integer closingDay, Integer dueDay) {
		String externalId = nextExternalId();
		Account account = new Account(null, externalId, "owner-" + externalId, kind, null, status, closingDay, dueDay);
		accountMapper.insert(account);
		return insertBalance(accountMapper.findByExternalId(externalId), kind, creditLimitCents);
	}

	private static String nextExternalId() {
		return "acc-" + ACCOUNT_SEQ.incrementAndGet() + "-"
				+ UUID.randomUUID().toString().replace("-", "").substring(0, 8);
	}

	private long insertBalance(Account saved, AccountKind kind, Long creditLimitCents) {
		long limit = kind == AccountKind.CREDIT_CARD ? creditLimitCents : 0L;
		balanceMapper.insert(new Balance(saved.id(), 0L, limit, 0L, 0L, 0L));
		return saved.id();
	}

	protected long systemAccountId(SystemCode code) {
		return accountMapper.findSystemAccountId(code);
	}

	protected String externalIdOf(long accountId) {
		Account account = accountMapper.findById(accountId);
		if (account == null) {
			throw new IllegalStateException("Conta não encontrada para id " + accountId);
		}
		return account.externalId();
	}

	protected void creditChecking(long checkingAccountId, long amountCents) {
		long pixClearing = systemAccountId(SystemCode.PIX_CLEARING);
		String eventId = "seed-credit-" + UUID.randomUUID();
		basePostingService.post(new PostingCommand(eventId, "Crédito inicial de teste", 1L, null, List.of(
				new PostingCommand.Leg("debit", pixClearing, EntryType.DEBIT, amountCents, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("credit", checkingAccountId, EntryType.CREDIT, amountCents, OperationType.PIX_RECEIPT))));
	}
}
