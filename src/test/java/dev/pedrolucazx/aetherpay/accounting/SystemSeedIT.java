package dev.pedrolucazx.aetherpay.accounting;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountStatus;
import dev.pedrolucazx.aetherpay.accounting.domain.SystemCode;

/** FR-002 / T024: banco novo pós-Flyway tem exatamente as 5 contas SYSTEM ativas, saldo zero. */
class SystemSeedIT extends MySqlIntegrationIT {

	@Autowired DataSource dataSource;

	@Test
	void bancoNovoContemExatamenteAsCincoContasSystemAtivasComSaldoZero() throws Exception {
		try (Connection connection = dataSource.getConnection()) {
			List<String> externalIds = new ArrayList<>();
			try (PreparedStatement ps = connection.prepareStatement(
					"SELECT external_id, owner_external_id, kind, status, system_code, statement_closing_day, statement_due_day "
							+ "FROM accounts ORDER BY id");
					ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					externalIds.add(rs.getString("external_id"));
					assertThat(rs.getString("owner_external_id")).isNull();
					assertThat(rs.getString("kind")).isEqualTo("SYSTEM");
					assertThat(rs.getString("status")).isEqualTo(AccountStatus.ACTIVE.name());
					assertThat(rs.getString("system_code")).isNotNull();
					assertThat(rs.getString("external_id")).isEqualTo("SYSTEM:" + rs.getString("system_code"));
					assertThat(rs.getObject("statement_closing_day")).isNull();
					assertThat(rs.getObject("statement_due_day")).isNull();
				}
			}
			assertThat(externalIds).containsExactlyInAnyOrderElementsOf(
					java.util.Arrays.stream(SystemCode.values()).map(c -> "SYSTEM:" + c.name()).toList());

			Set<String> seenCodes = new java.util.HashSet<>();
			try (PreparedStatement ps = connection.prepareStatement(
					"SELECT a.system_code, b.available_balance, b.credit_limit, b.credit_used, b.credit_reserved "
							+ "FROM accounts a JOIN balance_records b ON b.account_id = a.id WHERE a.kind = 'SYSTEM'");
					ResultSet rs = ps.executeQuery()) {
				while (rs.next()) {
					seenCodes.add(rs.getString("system_code"));
					assertThat(rs.getLong("available_balance")).isZero();
					assertThat(rs.getLong("credit_limit")).isZero();
					assertThat(rs.getLong("credit_used")).isZero();
					assertThat(rs.getLong("credit_reserved")).isZero();
				}
			}
			assertThat(seenCodes).hasSize(5);
			assertThat(seenCodes).containsExactlyInAnyOrderElementsOf(
					java.util.Arrays.stream(SystemCode.values()).map(Enum::name).toList());
		}
	}

	@Test
	void totalDeContasNoBancoNovoEhCinco() throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement("SELECT COUNT(*) FROM accounts");
				ResultSet rs = ps.executeQuery()) {
			assertThat(rs.next()).isTrue();
			assertThat(rs.getInt(1)).isEqualTo(5);
		}
	}
}
