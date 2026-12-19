package dev.pedrolucazx.aetherpay.accounting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;

/** FR-013: ledger append-only também no banco (triggers BEFORE UPDATE/DELETE abortam com SQLSTATE 45000). */
class LedgerAppendOnlyIT extends MySqlIntegrationIT {

	@Autowired DataSource dataSource;

	private long accountId() {
		return newAccount(AccountKind.CHECKING);
	}

	private void insertEntry(Connection connection, long accountId, String key, long amountCents,
			int transactionId, Integer pixReceiptId) throws SQLException {
		try (PreparedStatement ps = connection.prepareStatement(
				"INSERT INTO ledger_entries (entry_uuid, posting_id, posting_key, transaction_id, pix_receipt_id, "
						+ "account_id, entry_type, operation_type, amount_cents, balance_after_cents, description, leg_count) "
						+ "VALUES (?, ?, ?, ?, ?, ?, 'DEBIT', 'PURCHASE_CAPTURE', ?, ?, 'teste', 2)")) {
			ps.setString(1, UUID.randomUUID().toString());
			ps.setString(2, UUID.randomUUID().toString());
			ps.setString(3, key);
			if (transactionId == 0) {
				ps.setNull(4, Types.BIGINT);
			} else {
				ps.setInt(4, transactionId);
			}
			if (pixReceiptId == null) {
				ps.setNull(5, Types.BIGINT);
			} else {
				ps.setInt(5, pixReceiptId);
			}
			ps.setLong(6, accountId);
			ps.setLong(7, amountCents);
			ps.setLong(8, amountCents);
			ps.executeUpdate();
		}
	}

	@Test
	void updateEDeletePorSqlCruSaoAbortadosComSqlState45000() throws Exception {
		long accountId = accountId();
		String key = "append-only-" + UUID.randomUUID();
		try (Connection connection = dataSource.getConnection()) {
			insertEntry(connection, accountId, key, 100, 1, null);

			assertThatThrownBy(() -> {
				try (Statement st = connection.createStatement()) {
					st.executeUpdate("UPDATE ledger_entries SET description = 'mudou' WHERE posting_key = '" + key + "'");
				}
			}).isInstanceOf(SQLException.class)
					.satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("45000"));

			assertThatThrownBy(() -> {
				try (Statement st = connection.createStatement()) {
					st.executeUpdate("DELETE FROM ledger_entries WHERE posting_key = '" + key + "'");
				}
			}).isInstanceOf(SQLException.class)
					.satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("45000"));

			try (PreparedStatement ps = connection.prepareStatement(
					"SELECT description FROM ledger_entries WHERE posting_key = ?")) {
				ps.setString(1, key);
				try (var rs = ps.executeQuery()) {
					assertThat(rs.next()).isTrue();
					assertThat(rs.getString(1)).isEqualTo("teste");
				}
			}
		}
	}

	@Test
	void insertContinuaFuncionandoEConstraintsRejeitamValorZeroOuOrigemInvalida() throws Exception {
		long accountId = accountId();
		try (Connection connection = dataSource.getConnection()) {
			// INSERT válido continua permitido.
			insertEntry(connection, accountId, "ok-" + UUID.randomUUID(), 10, 1, null);

			// amount_cents = 0 viola ck_ledger_amount.
			assertThatThrownBy(() -> insertEntry(connection, accountId, "zero-" + UUID.randomUUID(), 0, 1, null))
					.isInstanceOf(SQLException.class);

			// Origem ausente (ambos nulos) e dupla violam ck_ledger_ref.
			assertThatThrownBy(() -> insertEntry(connection, accountId, "sem-origem-" + UUID.randomUUID(), 10, 0, null))
					.isInstanceOf(SQLException.class);
			assertThatThrownBy(() -> insertEntry(connection, accountId, "dupla-origem-" + UUID.randomUUID(), 10, 1, 2))
					.isInstanceOf(SQLException.class);
		}
	}
}
