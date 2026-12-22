package dev.pedrolucazx.aetherpay.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import dev.pedrolucazx.aetherpay.accounting.MySqlIntegrationIT;
import dev.pedrolucazx.aetherpay.infrastructure.service.OutboxService;

class OutboxServiceIT extends MySqlIntegrationIT {
	@Autowired OutboxService outboxService;
	@Autowired TransactionTemplate transactionTemplate;
	@Autowired DataSource dataSource;

	@Test
	void appendDentroDeTransacaoGravaLinhaPendingComJson() throws Exception {
		String txUuid = UUID.randomUUID().toString();
		String eventId = "capture-" + txUuid;
		Map<String, Object> payload = Map.of(
				"eventId", eventId,
				"transactionId", txUuid,
				"capturedAmountCents", 2000L);

		transactionTemplate.executeWithoutResult(status ->
				outboxService.append(eventId, "TRANSACTION", txUuid, "PaymentCapturedEvent", payload));

		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT event_id, aggregate_type, aggregate_id, event_type, payload, status, retry_count "
								+ "FROM transactional_outbox WHERE event_id = ?")) {
			ps.setString(1, eventId);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getString("event_id")).isEqualTo(eventId);
				assertThat(rs.getString("aggregate_type")).isEqualTo("TRANSACTION");
				assertThat(rs.getString("aggregate_id")).isEqualTo(txUuid);
				assertThat(rs.getString("event_type")).isEqualTo("PaymentCapturedEvent");
				assertThat(rs.getString("status")).isEqualTo("PENDING");
				assertThat(rs.getInt("retry_count")).isZero();
				assertThat(rs.getString("payload"))
						.contains("\"eventId\"")
						.contains(eventId)
						.contains("\"capturedAmountCents\"")
						.contains("2000");
				assertThat(rs.next()).isFalse();
			}
		}
	}

	@Test
	void rollbackDoChamadorNaoDeixaLinhaNoOutbox() throws Exception {
		String txUuid = UUID.randomUUID().toString();
		String eventId = "capture-" + txUuid;

		transactionTemplate.executeWithoutResult(status -> {
			outboxService.append(eventId, "TRANSACTION", txUuid, "PaymentCapturedEvent", Map.of("eventId", eventId));
			status.setRollbackOnly();
		});

		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT COUNT(*) FROM transactional_outbox WHERE event_id = ?")) {
			ps.setString(1, eventId);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getInt(1)).isZero();
			}
		}
	}

	@Test
	void appendForaDeTransacaoLancaIllegalTransactionStateException() {
		String txUuid = UUID.randomUUID().toString();
		assertThatThrownBy(() -> outboxService.append(
				"capture-" + txUuid, "TRANSACTION", txUuid, "PaymentCapturedEvent", Map.of("k", "v")))
				.isInstanceOf(IllegalTransactionStateException.class);
	}
}
