package dev.pedrolucazx.aetherpay.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.TimeZone;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import dev.pedrolucazx.aetherpay.accounting.MySqlIntegrationIT;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountStatus;
import dev.pedrolucazx.aetherpay.accounting.domain.SystemCode;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class DebitPaymentIT extends MySqlIntegrationIT {
	private static TimeZone previousTimeZone;

	@Autowired MockMvc mockMvc;
	@Autowired DataSource dataSource;
	@Autowired JsonMapper jsonMapper;

	@BeforeAll
	static void setNonUtcJvmTimezone() {
		previousTimeZone = TimeZone.getDefault();
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
	}

	@AfterAll
	static void restoreJvmTimezone() {
		TimeZone.setDefault(previousTimeZone);
	}

	@Test
	void pagamentoNoDebitoComSaldoExatoCapturaGravaLedgerOutboxESemLogDaChave(CapturedOutput output)
			throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 2000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		long acquirerClearingId = systemAccountId(SystemCode.ACQUIRER_CLEARING);
		long clearingBefore = balanceMapper.findByAccountId(acquirerClearingId).availableCents();

		String buyerExt = externalIdOf(buyerId);
		String merchantExt = externalIdOf(merchantId);
		String key = "c22-capture-" + UUID.randomUUID();
		String body = """
				{
				  "buyerAccountId": "%s",
				  "merchantAccountId": "%s",
				  "amountCents": 2000,
				  "paymentMethod": "DEBIT_CARD"
				}
				""".formatted(buyerExt, merchantExt);

		MvcResult result = mockMvc.perform(post("/payments")
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andReturn();

		assertThat(result.getResponse().getStatus()).isEqualTo(201);
		assertThat(result.getResponse().getHeader("Location")).isNull();
		String rawResponse = result.getResponse().getContentAsString();
		assertThat(rawResponse).doesNotContain("\"id\"", "sourceAccountId", "targetAccountId");

		JsonNode json = jsonMapper.readTree(rawResponse);
		String txUuid = json.get("transactionId").asText();
		assertThat(UUID.fromString(txUuid)).isNotNull();
		assertThat(json.get("transactionStatus").asText()).isEqualTo("CAPTURED");
		assertThat(json.get("buyerAccountId").asText()).isEqualTo(buyerExt);
		assertThat(json.get("merchantAccountId").asText()).isEqualTo(merchantExt);
		assertThat(json.get("paymentMethod").asText()).isEqualTo("DEBIT_CARD");
		assertThat(json.get("installments").asInt()).isEqualTo(1);
		assertThat(json.get("amountCents").asLong()).isEqualTo(2000L);
		assertThat(json.get("capturedAmountCents").asLong()).isEqualTo(2000L);
		Instant capturedAt = Instant.parse(json.get("capturedAt").asText());
		assertThat(capturedAt).isBetween(Instant.now().minusSeconds(60), Instant.now().plusSeconds(5));

		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isZero();
		assertThat(balanceMapper.findByAccountId(merchantId).availableCents()).isZero();
		assertThat(balanceMapper.findByAccountId(acquirerClearingId).availableCents())
				.isEqualTo(clearingBefore + 2000L);

		long txInternalId;
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT id, transaction_uuid, status, rejection_code, amount_cents, captured_amount_cents, "
								+ "captured_at, TIMESTAMPDIFF(SECOND, created_at, captured_at) AS diff_sec "
								+ "FROM transactions WHERE idempotency_key = ?")) {
			ps.setString(1, key);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				txInternalId = rs.getLong("id");
				assertThat(rs.getString("transaction_uuid")).isEqualTo(txUuid);
				assertThat(rs.getString("status")).isEqualTo("CAPTURED");
				assertThat(rs.getString("rejection_code")).isNull();
				assertThat(rs.getLong("amount_cents")).isEqualTo(2000L);
				assertThat(rs.getLong("captured_amount_cents")).isEqualTo(2000L);
				assertThat(rs.getTimestamp("captured_at")).isNotNull();
				assertThat(rs.getLong("diff_sec")).isBetween(-5L, 5L);
				assertThat(rs.next()).isFalse();
			}
		}

		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT posting_id, posting_key, account_id, entry_type, operation_type, amount_cents, "
								+ "balance_after_cents FROM ledger_entries WHERE transaction_id = ? ORDER BY id ASC")) {
			ps.setLong(1, txInternalId);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				String postingId = rs.getString("posting_id");
				assertThat(rs.getString("posting_key")).isEqualTo("capture-" + txUuid + ":debit");
				assertThat(rs.getLong("account_id")).isEqualTo(buyerId);
				assertThat(rs.getString("entry_type")).isEqualTo("DEBIT");
				assertThat(rs.getString("operation_type")).isEqualTo("PURCHASE_CAPTURE");
				assertThat(rs.getLong("amount_cents")).isEqualTo(2000L);
				assertThat(rs.getLong("balance_after_cents")).isZero();

				assertThat(rs.next()).isTrue();
				assertThat(rs.getString("posting_id")).isEqualTo(postingId);
				assertThat(rs.getString("posting_key")).isEqualTo("capture-" + txUuid + ":credit");
				assertThat(rs.getLong("account_id")).isEqualTo(acquirerClearingId);
				assertThat(rs.getString("entry_type")).isEqualTo("CREDIT");
				assertThat(rs.getString("operation_type")).isEqualTo("PURCHASE_CAPTURE");
				assertThat(rs.getLong("amount_cents")).isEqualTo(2000L);
				assertThat(rs.getLong("balance_after_cents")).isEqualTo(clearingBefore + 2000L);
				assertThat(rs.next()).isFalse();
			}
		}

		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT event_id, aggregate_type, aggregate_id, event_type, status, payload "
								+ "FROM transactional_outbox WHERE aggregate_id = ?")) {
			ps.setString(1, txUuid);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getString("event_id")).isEqualTo("capture-" + txUuid);
				assertThat(rs.getString("aggregate_type")).isEqualTo("TRANSACTION");
				assertThat(rs.getString("aggregate_id")).isEqualTo(txUuid);
				assertThat(rs.getString("event_type")).isEqualTo("PaymentCapturedEvent");
				assertThat(rs.getString("status")).isEqualTo("PENDING");
				String rawPayload = rs.getString("payload");
				assertThat(rawPayload).doesNotContain("\"id\"", "sourceAccountId", "targetAccountId");
				JsonNode payload = jsonMapper.readTree(rawPayload);
				assertThat(payload.get("eventId").asText()).isEqualTo("capture-" + txUuid);
				assertThat(payload.get("transactionId").asText()).isEqualTo(txUuid);
				assertThat(payload.get("buyerAccountId").asText()).isEqualTo(buyerExt);
				assertThat(payload.get("merchantAccountId").asText()).isEqualTo(merchantExt);
				assertThat(payload.get("paymentMethod").asText()).isEqualTo("DEBIT_CARD");
				assertThat(payload.get("installments").asInt()).isEqualTo(1);
				assertThat(payload.get("capturedAmountCents").asLong()).isEqualTo(2000L);
				assertThat(Instant.parse(payload.get("capturedAt").asText())).isEqualTo(capturedAt);
				assertThat(rs.next()).isFalse();
			}
		}

		String logs = output.getOut() + output.getErr();
		assertThat(logs).contains(txUuid).contains("CAPTURED");
		assertThat(logs).doesNotContain(key, buyerExt, merchantExt);
	}

	@Test
	void contaInexistenteOuTipoErradoRejeitaComPrecedenciaSemGravarTransacao() throws Exception {
		long checkingId = newAccount(AccountKind.CHECKING);
		long merchantId = newAccount(AccountKind.MERCHANT);
		long cardId = newAccount(AccountKind.CREDIT_CARD);
		String checkingExt = externalIdOf(checkingId);
		String merchantExt = externalIdOf(merchantId);
		String cardExt = externalIdOf(cardId);

		assertErrorWithoutTransaction("inexistente-" + UUID.randomUUID(), merchantExt, 404, "ACCOUNT_NOT_FOUND");
		assertErrorWithoutTransaction(checkingExt, "inexistente-" + UUID.randomUUID(), 404, "ACCOUNT_NOT_FOUND");
		assertErrorWithoutTransaction(merchantExt, merchantExt, 400, "VALIDATION_ERROR");
		assertErrorWithoutTransaction(checkingExt, checkingExt, 400, "VALIDATION_ERROR");
		assertErrorWithoutTransaction(cardExt, merchantExt, 400, "VALIDATION_ERROR");
		assertErrorWithoutTransaction("inexistente-" + UUID.randomUUID(), checkingExt, 404, "ACCOUNT_NOT_FOUND");
		assertErrorWithoutTransaction(merchantExt, "inexistente-" + UUID.randomUUID(), 404, "ACCOUNT_NOT_FOUND");
	}

	@Test
	void externalIdForaDoFormatoRetorna400ProblemDetailsSemGravarTransacao() throws Exception {
		long checkingId = newAccount(AccountKind.CHECKING);
		long merchantId = newAccount(AccountKind.MERCHANT);

		assertErrorWithoutTransaction("buyer com espaco", externalIdOf(merchantId), 400, "VALIDATION_ERROR");
		assertErrorWithoutTransaction(externalIdOf(checkingId), "merchant com espaco", 400, "VALIDATION_ERROR");
	}

	@Test
	void falhaNoOutboxDesfazTransacaoSaldoELedgerAtomicamente() throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 2000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String key = "atomic-" + UUID.randomUUID();

		try (Connection connection = dataSource.getConnection();
				Statement st = connection.createStatement()) {
			st.execute("RENAME TABLE transactional_outbox TO transactional_outbox_disabled");
		}
		try {
			MvcResult result = mockMvc.perform(post("/payments")
					.header("Idempotency-Key", key)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":2000,"paymentMethod":"DEBIT_CARD"}
							""".formatted(externalIdOf(buyerId), externalIdOf(merchantId))))
					.andReturn();

			assertThat(result.getResponse().getStatus()).isEqualTo(500);
			assertThat(result.getResponse().getContentType()).contains("application/problem+json");
			assertThat(result.getResponse().getContentAsString()).contains("\"code\":\"INTERNAL_ERROR\"");
		} finally {
			try (Connection connection = dataSource.getConnection();
					Statement st = connection.createStatement()) {
				st.execute("RENAME TABLE transactional_outbox_disabled TO transactional_outbox");
			}
		}

		assertThat(countTransactionsByKey(key)).isZero();
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(2000L);
		assertThat(ledgerMapper.findPage(buyerId, 100, 0)).hasSize(1);
	}

	@Test
	void c2_2_recusaPorSaldoInsuficienteDepoisCapturaComChaveNovaSemAlterarRecusada(CapturedOutput output)
			throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 2000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		long clearingId = systemAccountId(SystemCode.ACQUIRER_CLEARING);
		long clearingBefore = balanceMapper.findByAccountId(clearingId).availableCents();
		String buyerExt = externalIdOf(buyerId);
		String merchantExt = externalIdOf(merchantId);

		String rejectedKey = "c22-reject-" + UUID.randomUUID();
		MvcResult rejectResult = mockMvc.perform(post("/payments")
				.header("Idempotency-Key", rejectedKey)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":2500,"paymentMethod":"DEBIT_CARD"}
						""".formatted(buyerExt, merchantExt)))
				.andReturn();

		assertThat(rejectResult.getResponse().getStatus()).isEqualTo(422);
		assertThat(rejectResult.getResponse().getContentType()).contains("application/problem+json");
		JsonNode rejectJson = jsonMapper.readTree(rejectResult.getResponse().getContentAsString());
		String rejectedTxUuid = rejectJson.get("transactionId").asString();
		assertThat(UUID.fromString(rejectedTxUuid)).isNotNull();
		assertThat(rejectJson.get("code").asString()).isEqualTo("INSUFFICIENT_FUNDS_OR_LIMIT");
		assertThat(rejectJson.get("transactionStatus").asString()).isEqualTo("REJECTED");

		assertRejectedRow(rejectedKey, rejectedTxUuid, "INSUFFICIENT_FUNDS_OR_LIMIT", 2500L);
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(2000L);
		assertThat(balanceMapper.findByAccountId(clearingId).availableCents()).isEqualTo(clearingBefore);
		assertThat(ledgerMapper.findPage(buyerId, 100, 0)).hasSize(1);
		assertThat(countOutboxByAggregateId(rejectedTxUuid)).isZero();

		String logs = output.getOut() + output.getErr();
		assertThat(logs).contains(rejectedTxUuid).contains("REJECTED").contains("INSUFFICIENT_FUNDS_OR_LIMIT");
		assertThat(logs).doesNotContain(rejectedKey, buyerExt, merchantExt);

		String captureKey = "c22-ok-" + UUID.randomUUID();
		MvcResult captureResult = mockMvc.perform(post("/payments")
				.header("Idempotency-Key", captureKey)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":2000,"paymentMethod":"DEBIT_CARD"}
						""".formatted(buyerExt, merchantExt)))
				.andReturn();

		assertThat(captureResult.getResponse().getStatus()).isEqualTo(201);
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isZero();
		assertRejectedRow(rejectedKey, rejectedTxUuid, "INSUFFICIENT_FUNDS_OR_LIMIT", 2500L);
	}

	@Test
	void contaNaoAtivaDeCompradorOuLojistaRecusaEPrevaleceSobreSaldo() throws Exception {
		long activeBuyer = newAccount(AccountKind.CHECKING);
		creditChecking(activeBuyer, 5000L);
		long activeMerchant = newAccount(AccountKind.MERCHANT);
		long blockedBuyer = newAccountWithStatus(AccountKind.CHECKING, AccountStatus.BLOCKED);
		creditChecking(blockedBuyer, 5000L);
		long suspendedBuyer = newAccountWithStatus(AccountKind.CHECKING, AccountStatus.SUSPENDED);
		creditChecking(suspendedBuyer, 5000L);
		long blockedEmptyBuyer = newAccountWithStatus(AccountKind.CHECKING, AccountStatus.BLOCKED);
		long blockedMerchant = newAccountWithStatus(AccountKind.MERCHANT, AccountStatus.BLOCKED);
		long suspendedMerchant = newAccountWithStatus(AccountKind.MERCHANT, AccountStatus.SUSPENDED);

		assertAccountNotActiveRejected(blockedBuyer, activeMerchant, 1000L, 5000L);
		assertAccountNotActiveRejected(suspendedBuyer, activeMerchant, 1000L, 5000L);
		assertAccountNotActiveRejected(activeBuyer, blockedMerchant, 1000L, 5000L);
		assertAccountNotActiveRejected(activeBuyer, suspendedMerchant, 1000L, 5000L);
		assertAccountNotActiveRejected(blockedEmptyBuyer, activeMerchant, 1000L, 0L);
	}

	private void assertAccountNotActiveRejected(long buyerId, long merchantId, long amountCents,
			long expectedBuyerBalance) throws Exception {
		String key = "inactive-" + UUID.randomUUID();
		MvcResult result = mockMvc.perform(post("/payments")
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":%d,"paymentMethod":"DEBIT_CARD"}
						""".formatted(externalIdOf(buyerId), externalIdOf(merchantId), amountCents)))
				.andReturn();

		assertThat(result.getResponse().getStatus()).isEqualTo(422);
		String raw = result.getResponse().getContentAsString();
		assertThat(raw).doesNotContain("comprador", "lojista");
		JsonNode json = jsonMapper.readTree(raw);
		String txUuid = json.get("transactionId").asString();
		assertThat(json.get("code").asString()).isEqualTo("ACCOUNT_NOT_ACTIVE");
		assertThat(json.get("transactionStatus").asString()).isEqualTo("REJECTED");
		assertRejectedRow(key, txUuid, "ACCOUNT_NOT_ACTIVE", amountCents);
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(expectedBuyerBalance);
		assertThat(countOutboxByAggregateId(txUuid)).isZero();
	}

	private void assertRejectedRow(String key, String expectedUuid, String expectedCode, long expectedAmount)
			throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT transaction_uuid, status, rejection_code, amount_cents, captured_amount_cents, "
								+ "captured_at FROM transactions WHERE idempotency_key = ?")) {
			ps.setString(1, key);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getString("transaction_uuid")).isEqualTo(expectedUuid);
				assertThat(rs.getString("status")).isEqualTo("REJECTED");
				assertThat(rs.getString("rejection_code")).isEqualTo(expectedCode);
				assertThat(rs.getLong("amount_cents")).isEqualTo(expectedAmount);
				assertThat(rs.getLong("captured_amount_cents")).isZero();
				assertThat(rs.getTimestamp("captured_at")).isNull();
				assertThat(rs.next()).isFalse();
			}
		}
	}

	private int countOutboxByAggregateId(String aggregateId) throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT COUNT(*) FROM transactional_outbox WHERE aggregate_id = ?")) {
			ps.setString(1, aggregateId);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				return rs.getInt(1);
			}
		}
	}

	private void assertErrorWithoutTransaction(String buyerExt, String merchantExt, int expectedStatus,
			String expectedCode) throws Exception {
		String key = "err-" + UUID.randomUUID();
		MvcResult result = mockMvc.perform(post("/payments")
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
						""".formatted(buyerExt, merchantExt)))
				.andReturn();

		assertThat(result.getResponse().getStatus()).isEqualTo(expectedStatus);
		assertThat(result.getResponse().getContentType()).contains("application/problem+json");
		assertThat(result.getResponse().getContentAsString())
				.contains("\"code\":\"" + expectedCode + "\"")
				.doesNotContain("transactionId", "transactionStatus");
		assertThat(countTransactionsByKey(key)).isZero();
	}

	private int countTransactionsByKey(String key) throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT COUNT(*) FROM transactions WHERE idempotency_key = ?")) {
			ps.setString(1, key);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				return rs.getInt(1);
			}
		}
	}
}
