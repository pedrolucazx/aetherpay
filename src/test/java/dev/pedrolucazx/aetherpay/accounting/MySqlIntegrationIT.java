package dev.pedrolucazx.aetherpay.accounting;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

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

/**
 * Base dos testes de integração: MySQL 8 real via Testcontainers, Flyway aplicando
 * {@code db/migration}. Cada classe ganha um banco novo (ledger vazio), então as asserções usam
 * deltas por conta e nunca limpam o ledger — o trigger proíbe DELETE/UPDATE (FR-013).
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class MySqlIntegrationIT {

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
}
