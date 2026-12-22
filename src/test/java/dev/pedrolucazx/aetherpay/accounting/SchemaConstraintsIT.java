package dev.pedrolucazx.aetherpay.accounting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.Balance;
import dev.pedrolucazx.aetherpay.accounting.domain.LedgerEntry;

class SchemaConstraintsIT extends MySqlIntegrationIT {
	@Autowired DataSource dataSource;

	@Test
	void sessaoEmUtcECollationBinAlinhadasAoCompose() throws Exception {
		try (Connection connection = dataSource.getConnection();
				Statement statement = connection.createStatement();
				ResultSet rs = statement.executeQuery(
						"SELECT @@global.time_zone, @@session.time_zone, @@collation_server")) {
			assertThat(rs.next()).isTrue();

			assertThat(rs.getString(1)).isEqualTo("-03:00");
			assertThat(rs.getString(2)).isEqualTo("+00:00");
			assertThat(rs.getString(3)).isEqualTo("utf8mb4_bin");
		}
	}

	@Test
	void composeEFlagsDoMysqlCobremFusoCollationTriggersELockTimeout() throws Exception {
		String compose = Files.readString(Path.of("compose.yaml"));
		assertThat(compose).contains(
				"--innodb-lock-wait-timeout=3",
				"--character-set-server=utf8mb4",
				"--collation-server=utf8mb4_bin",
				"--default-time-zone=+00:00",
				"--log-bin-trust-function-creators=1");
		String properties = Files.readString(Path.of("src/main/resources/application.properties"));
		assertThat(properties).contains("spring.datasource.hikari.connection-init-sql=SET time_zone = '+00:00'");
	}

	@Test
	void flywayMigraBancoNovoComoUsuarioNaoRootComTriggers() throws Exception {
		String db = "fly_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
		try (Connection root = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
				Statement statement = root.createStatement()) {
			statement.execute("CREATE DATABASE " + db + " CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
			statement.execute("GRANT ALL PRIVILEGES ON " + db + ".* TO 'aetherpay'@'%'");
		}
		String url = MYSQL.getJdbcUrl().replace("/" + MYSQL.getDatabaseName(), "/" + db);
		assertThat(url).doesNotContain(MYSQL.getDatabaseName());
		var result = Flyway.configure()
				.dataSource(url, "aetherpay", "aetherpay")
				.locations("classpath:db/migration")
				.load()
				.migrate();
		assertThat(result.migrationsExecuted).isEqualTo(6);

		List<String> triggers = new ArrayList<>();
		try (Connection connection = DriverManager.getConnection(url, "aetherpay", "aetherpay");
				PreparedStatement ps = connection.prepareStatement(
						"SELECT TRIGGER_NAME FROM information_schema.TRIGGERS "
								+ "WHERE TRIGGER_SCHEMA = ? AND EVENT_OBJECT_TABLE = 'ledger_entries' "
								+ "ORDER BY TRIGGER_NAME")) {
			ps.setString(1, db);
			try (ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					triggers.add(rs.getString(1));
				}
			}
		}
		assertThat(triggers).containsExactly("ledger_entries_no_delete", "ledger_entries_no_update");
		try (Connection root = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
				Statement statement = root.createStatement()) {
			statement.execute("DROP DATABASE " + db);
		}
	}

	@Test
	void createdAtLidoSemDeslocamentoEmUtc() throws Exception {
		long accountId = newAccount(AccountKind.CHECKING);
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"INSERT INTO ledger_entries (entry_uuid, posting_id, posting_key, transaction_id, "
								+ "account_id, entry_type, operation_type, amount_cents, balance_after_cents, "
								+ "description, leg_count, created_at) "
								+ "VALUES (?, ?, ?, 1, ?, 'DEBIT', 'PURCHASE_CAPTURE', 100, 100, 'utc', 2, "
								+ "TIMESTAMP '2026-01-01 00:00:01')")) {
			ps.setString(1, UUID.randomUUID().toString());
			ps.setString(2, UUID.randomUUID().toString());
			ps.setString(3, "evt-utc:" + UUID.randomUUID());
			ps.setLong(4, accountId);
			ps.executeUpdate();
		}

		LedgerEntry entry = ledgerMapper.findPage(accountId, 10, 0).get(0);
		assertThat(entry.createdAt()).isEqualTo(LocalDateTime.of(2026, 1, 1, 0, 0, 1));
		assertThat(entry.createdAt().toInstant(ZoneOffset.UTC))
				.isEqualTo(Instant.parse("2026-01-01T00:00:01Z"));
	}

	@Test
	void colunasDoLedgerSeguemVarcharDaSpec() throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH "
								+ "FROM information_schema.COLUMNS "
								+ "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ledger_entries' "
								+ "AND COLUMN_NAME IN ('entry_uuid', 'posting_id', 'posting_key') "
								+ "ORDER BY COLUMN_NAME")) {
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getString(1)).isEqualTo("entry_uuid");
				assertThat(rs.getString(2)).isEqualTo("varchar");
				assertThat(rs.getLong(3)).isEqualTo(64L);
				assertThat(rs.next()).isTrue();
				assertThat(rs.getString(1)).isEqualTo("posting_id");
				assertThat(rs.getString(2)).isEqualTo("varchar");
				assertThat(rs.getLong(3)).isEqualTo(64L);
				assertThat(rs.next()).isTrue();
				assertThat(rs.getString(1)).isEqualTo("posting_key");
				assertThat(rs.getString(2)).isEqualTo("varchar");
				assertThat(rs.getLong(3)).isEqualTo(160L);
				assertThat(rs.next()).isFalse();
			}
		}
	}

	@Test
	void checksDeAccountsRejeitamLinhasInvalidas() throws Exception {
		try (Connection connection = dataSource.getConnection()) {
			assertRejected(connection,
					"INSERT INTO accounts (external_id, owner_external_id, kind, status, statement_closing_day) "
							+ "VALUES ('raw-" + UUID.randomUUID() + "', 'o', 'CHECKING', 'ACTIVE', 10)",
					"ck_account_card_days");
			assertRejected(connection,
					"INSERT INTO accounts (external_id, owner_external_id, kind, status, statement_closing_day, "
							+ "statement_due_day) VALUES ('raw-" + UUID.randomUUID()
							+ "', 'o', 'CREDIT_CARD', 'ACTIVE', 29, 10)",
					"ck_account_card_range");
			assertRejected(connection,
					"INSERT INTO accounts (external_id, owner_external_id, kind, status, statement_closing_day, "
							+ "statement_due_day) VALUES ('raw-" + UUID.randomUUID()
							+ "', 'o', 'CREDIT_CARD', 'ACTIVE', 10, 29)",
					"ck_account_due_range");
			assertRejected(connection,
					"INSERT INTO accounts (external_id, owner_external_id, kind, status) "
							+ "VALUES ('raw-" + UUID.randomUUID() + "', NULL, 'SYSTEM', 'ACTIVE')",
					"ck_account_system");
			assertRejected(connection,
					"INSERT INTO accounts (external_id, owner_external_id, kind, status) "
							+ "VALUES ('raw-" + UUID.randomUUID() + "', NULL, 'CHECKING', 'ACTIVE')",
					"ck_account_owner");
		}
	}

	@Test
	void checkDeBalanceRejeitaCreditosInvalidosEAceitaLimiteExato() throws Exception {
		try (Connection connection = dataSource.getConnection()) {
			long accountId = insertRawAccount(connection);
			assertRejected(connection,
					"INSERT INTO balance_records (account_id, credit_limit, credit_used, credit_reserved) "
							+ "VALUES (" + accountId + ", 0, -1, 0)",
					"ck_balance_credit");
			assertRejected(connection,
					"INSERT INTO balance_records (account_id, credit_limit, credit_used, credit_reserved) "
							+ "VALUES (" + accountId + ", 0, 0, -1)",
					"ck_balance_credit");
			assertRejected(connection,
					"INSERT INTO balance_records (account_id, credit_limit, credit_used, credit_reserved) "
							+ "VALUES (" + accountId + ", -1, 0, 0)",
					"ck_balance_credit");
			assertRejected(connection,
					"INSERT INTO balance_records (account_id, credit_limit, credit_used, credit_reserved) "
							+ "VALUES (" + accountId + ", 100, 60, 50)",
					"ck_balance_credit");

			long validAccountId = insertRawAccount(connection);
			try (Statement statement = connection.createStatement()) {
				statement.executeUpdate(
						"INSERT INTO balance_records (account_id, credit_limit, credit_used, credit_reserved) "
								+ "VALUES (" + validAccountId + ", 100, 60, 40)");
			}
			Balance balance = balanceMapper.findByAccountId(validAccountId);
			assertThat(balance.creditUsedCents()).isEqualTo(60L);
			assertThat(balance.creditReservedCents()).isEqualTo(40L);
		}
	}

	@Test
	void fkDeLedgerRejeitaTransactionInexistente() throws Exception {
		long accountId = newAccount(AccountKind.CHECKING);
		try (Connection connection = dataSource.getConnection()) {
			assertRejected(connection,
					"INSERT INTO ledger_entries (entry_uuid, posting_id, posting_key, transaction_id, "
							+ "account_id, entry_type, operation_type, amount_cents, balance_after_cents, "
							+ "description, leg_count) "
							+ "VALUES ('" + UUID.randomUUID() + "', '" + UUID.randomUUID() + "', 'orphan:"
							+ UUID.randomUUID() + "', 999999, " + accountId
							+ ", 'DEBIT', 'PURCHASE_CAPTURE', 100, 0, 'orfao', 2)",
					"fk_ledger_transaction");
		}
	}

	@Test
	void checksDeTransactionsRejeitamLinhasInvalidas() throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		long merchantId = newAccount(AccountKind.MERCHANT);
		try (Connection connection = dataSource.getConnection()) {
			assertRejected(connection,
					insertTransactionSql(buyerId, merchantId, "CAPTURED", null, 0, 0, 0),
					"ck_tx_amount");
			assertRejected(connection,
					insertTransactionSql(buyerId, merchantId, "CAPTURED", null, 100, 101, 0),
					"ck_tx_captured");
			assertRejected(connection,
					insertTransactionSql(buyerId, merchantId, "CAPTURED", null, 100, 100, 101),
					"ck_tx_refunded");
			assertRejected(connection,
					insertTransactionSql(buyerId, merchantId, "REJECTED", null, 100, 0, 0),
					"ck_tx_rejection");
			assertRejected(connection,
					insertTransactionSql(buyerId, merchantId, "CAPTURED", "'INSUFFICIENT_FUNDS_OR_LIMIT'", 100, 100, 0),
					"ck_tx_rejection");
		}
	}

	@Test
	void v6FalhaComLancamentoOrfaoSemCorrigirDados() throws Exception {
		String db = "fly_v6_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
		try (Connection root = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
				Statement statement = root.createStatement()) {
			statement.execute("CREATE DATABASE " + db + " CHARACTER SET utf8mb4 COLLATE utf8mb4_bin");
			statement.execute("GRANT ALL PRIVILEGES ON " + db + ".* TO 'aetherpay'@'%'");
		}
		String url = MYSQL.getJdbcUrl().replace("/" + MYSQL.getDatabaseName(), "/" + db);
		try {
			var v5 = Flyway.configure()
					.dataSource(url, "aetherpay", "aetherpay")
					.locations("classpath:db/migration")
					.target("5")
					.load()
					.migrate();
			assertThat(v5.migrationsExecuted).isEqualTo(5);

			String orphanKey = "orphan-" + UUID.randomUUID();
			try (Connection connection = DriverManager.getConnection(url, "aetherpay", "aetherpay");
					PreparedStatement ps = connection.prepareStatement(
							"INSERT INTO ledger_entries (entry_uuid, posting_id, posting_key, transaction_id, "
									+ "account_id, entry_type, operation_type, amount_cents, balance_after_cents, "
									+ "description, leg_count) "
									+ "VALUES (?, ?, ?, 999999, 1, 'DEBIT', 'PURCHASE_CAPTURE', 100, 0, 'orfao', 2)")) {
				ps.setString(1, UUID.randomUUID().toString());
				ps.setString(2, UUID.randomUUID().toString());
				ps.setString(3, orphanKey);
				ps.executeUpdate();
			}

			assertThatThrownBy(() -> Flyway.configure()
					.dataSource(url, "aetherpay", "aetherpay")
					.locations("classpath:db/migration")
					.load()
					.migrate())
					.isInstanceOf(FlywayException.class);

			try (Connection connection = DriverManager.getConnection(url, "aetherpay", "aetherpay");
					PreparedStatement ps = connection.prepareStatement(
							"SELECT COUNT(*) FROM ledger_entries WHERE posting_key = ?")) {
				ps.setString(1, orphanKey);
				try (ResultSet rs = ps.executeQuery()) {
					assertThat(rs.next()).isTrue();
					assertThat(rs.getInt(1)).isEqualTo(1);
				}
			}
		} finally {
			try (Connection root = DriverManager.getConnection(MYSQL.getJdbcUrl(), "root", MYSQL.getPassword());
					Statement statement = root.createStatement()) {
				statement.execute("DROP DATABASE IF EXISTS " + db);
			}
		}
	}

	private static String insertTransactionSql(long buyerId, long merchantId, String status, String rejectionCodeSql,
			long amountCents, long capturedAmountCents, long refundedAmountCents) {
		return "INSERT INTO transactions (transaction_uuid, idempotency_key, source_account_id, "
				+ "target_account_id, payment_method, installments, status, rejection_code, "
				+ "amount_cents, captured_amount_cents, refunded_amount_cents) VALUES ('"
				+ UUID.randomUUID() + "', 'key-" + UUID.randomUUID() + "', " + buyerId + ", " + merchantId
				+ ", 'DEBIT_CARD', 1, '" + status + "', " + rejectionCodeSql + ", " + amountCents + ", "
				+ capturedAmountCents + ", " + refundedAmountCents + ")";
	}

	private static long insertRawAccount(Connection connection) throws SQLException {
		try (PreparedStatement ps = connection.prepareStatement(
				"INSERT INTO accounts (external_id, owner_external_id, kind, status) "
						+ "VALUES (?, 'o', 'CHECKING', 'ACTIVE')",
				Statement.RETURN_GENERATED_KEYS)) {
			ps.setString(1, "raw-" + UUID.randomUUID());
			ps.executeUpdate();
			try (ResultSet keys = ps.getGeneratedKeys()) {
				assertThat(keys.next()).isTrue();
				return keys.getLong(1);
			}
		}
	}

	private static void assertRejected(Connection connection, String sql, String constraintName) throws SQLException {
		try (Statement statement = connection.createStatement()) {
			assertThatThrownBy(() -> statement.executeUpdate(sql))
					.isInstanceOf(SQLException.class)
					.hasMessageContaining(constraintName);
		}
	}
}
