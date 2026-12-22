package dev.pedrolucazx.aetherpay.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import dev.pedrolucazx.aetherpay.accounting.MySqlIntegrationIT;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
class PaymentIdempotencyIT extends MySqlIntegrationIT {
	@Autowired MockMvc mockMvc;
	@Autowired DataSource dataSource;
	@Autowired JsonMapper jsonMapper;

	@Test
	void repetirCapturaRetorna201ComCorpoIdenticoESemSegundoEfeito() throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 3000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String buyerExt = externalIdOf(buyerId);
		String merchantExt = externalIdOf(merchantId);
		String key = "idem-cap-" + UUID.randomUUID();
		String body = """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":2000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, merchantExt);

		MvcResult first = postPayment(key, body);
		assertThat(first.getResponse().getStatus()).isEqualTo(201);
		JsonNode firstJson = jsonMapper.readTree(first.getResponse().getContentAsString());
		String txUuid = firstJson.get("transactionId").asString();

		MvcResult second = postPayment(key, body);
		assertThat(second.getResponse().getStatus()).isEqualTo(201);
		assertThat(jsonMapper.readTree(second.getResponse().getContentAsString())).isEqualTo(firstJson);

		long txInternalId = singleTransactionIdByKey(key);
		assertThat(countLedgerByTransactionId(txInternalId)).isEqualTo(2);
		assertThat(countOutboxByAggregateId(txUuid)).isEqualTo(1);
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(1000L);
	}

	@Test
	void repetirRecusaAposReceberSaldoRetorna422ComMesmoCorpo() throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 1000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String buyerExt = externalIdOf(buyerId);
		String merchantExt = externalIdOf(merchantId);
		String key = "idem-rej-" + UUID.randomUUID();
		String body = """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":2500,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, merchantExt);

		MvcResult first = postPayment(key, body);
		assertThat(first.getResponse().getStatus()).isEqualTo(422);
		JsonNode firstJson = jsonMapper.readTree(first.getResponse().getContentAsString());
		assertThat(firstJson.get("code").asString()).isEqualTo("INSUFFICIENT_FUNDS_OR_LIMIT");
		String txUuid = firstJson.get("transactionId").asString();

		creditChecking(buyerId, 5000L);
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(6000L);

		MvcResult second = postPayment(key, body);
		assertThat(second.getResponse().getStatus()).isEqualTo(422);
		assertThat(jsonMapper.readTree(second.getResponse().getContentAsString())).isEqualTo(firstJson);

		long txInternalId = singleTransactionIdByKey(key);
		assertThat(countLedgerByTransactionId(txInternalId)).isZero();
		assertThat(countOutboxByAggregateId(txUuid)).isZero();
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(6000L);
	}

	@Test
	void mesmaChaveComConteudoDiferenteRetorna409EMeioOuParcelasDiferentesDao400() throws Exception {
		long buyer1 = newAccount(AccountKind.CHECKING);
		creditChecking(buyer1, 2000L);
		long buyer2 = newAccount(AccountKind.CHECKING);
		creditChecking(buyer2, 2000L);
		long merchant1 = newAccount(AccountKind.MERCHANT);
		long merchant2 = newAccount(AccountKind.MERCHANT);
		String key = "idem-conf-" + UUID.randomUUID();

		MvcResult first = postPayment(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyer1), externalIdOf(merchant1)));
		assertThat(first.getResponse().getStatus()).isEqualTo(201);

		assertConflict(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyer2), externalIdOf(merchant1)));
		assertConflict(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyer1), externalIdOf(merchant2)));
		assertConflict(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1001,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyer1), externalIdOf(merchant1)));

		MvcResult diffMethod = postPayment(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"PIX"}
				""".formatted(externalIdOf(buyer1), externalIdOf(merchant1)));
		assertThat(diffMethod.getResponse().getStatus()).isEqualTo(400);
		assertThat(diffMethod.getResponse().getContentAsString()).contains("\"code\":\"VALIDATION_ERROR\"");

		MvcResult diffInstallments = postPayment(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD","installments":2}
				""".formatted(externalIdOf(buyer1), externalIdOf(merchant1)));
		assertThat(diffInstallments.getResponse().getStatus()).isEqualTo(400);
		assertThat(diffInstallments.getResponse().getContentAsString()).contains("\"code\":\"VALIDATION_ERROR\"");

		singleTransactionIdByKey(key);
		assertThat(balanceMapper.findByAccountId(buyer1).availableCents()).isEqualTo(1000L);
		assertThat(balanceMapper.findByAccountId(buyer2).availableCents()).isEqualTo(2000L);
	}

	@Test
	void mesmaChaveComInstallmentsAusenteEDepois1ERepeticao() throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 3000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String buyerExt = externalIdOf(buyerId);
		String merchantExt = externalIdOf(merchantId);
		String key = "idem-inst-" + UUID.randomUUID();

		MvcResult first = postPayment(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, merchantExt));
		assertThat(first.getResponse().getStatus()).isEqualTo(201);
		JsonNode firstJson = jsonMapper.readTree(first.getResponse().getContentAsString());

		MvcResult second = postPayment(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD","installments":1}
				""".formatted(buyerExt, merchantExt));
		assertThat(second.getResponse().getStatus()).isEqualTo(201);
		assertThat(jsonMapper.readTree(second.getResponse().getContentAsString())).isEqualTo(firstJson);
		singleTransactionIdByKey(key);
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(2000L);
	}

	@Test
	void chaveJaUsadaComContaInexistenteOuTipoErradoDa409EMalformatadaDa400() throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 2000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String buyerExt = externalIdOf(buyerId);
		String merchantExt = externalIdOf(merchantId);
		String key = "idem-prec-" + UUID.randomUUID();

		MvcResult first = postPayment(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, merchantExt));
		assertThat(first.getResponse().getStatus()).isEqualTo(201);

		assertConflict(key, """
				{"buyerAccountId":"missing-%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(UUID.randomUUID(), merchantExt));
		assertConflict(key, """
				{"buyerAccountId":"%s","merchantAccountId":"missing-%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, UUID.randomUUID()));
		assertConflict(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(merchantExt, merchantExt));
		assertConflict(key, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, buyerExt));

		MvcResult invalidFormat = postPayment(key, """
				{"buyerAccountId":"buyer com espaco","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(merchantExt));
		assertThat(invalidFormat.getResponse().getStatus()).isEqualTo(400);
		assertThat(invalidFormat.getResponse().getContentAsString()).contains("\"code\":\"VALIDATION_ERROR\"");
	}

	@Test
	void chaveUsadaEm400Ou404ContinuaLivreParaCapturarDepois() throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 5000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String buyerExt = externalIdOf(buyerId);
		String merchantExt = externalIdOf(merchantId);

		String key400Input = "free-400-in-" + UUID.randomUUID();
		assertThat(postPayment(key400Input, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":0,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, merchantExt)).getResponse().getStatus()).isEqualTo(400);
		assertThat(postPayment(key400Input, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, merchantExt)).getResponse().getStatus()).isEqualTo(201);

		String key400Kind = "free-400-kind-" + UUID.randomUUID();
		assertThat(postPayment(key400Kind, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(merchantExt, merchantExt)).getResponse().getStatus()).isEqualTo(400);
		assertThat(postPayment(key400Kind, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, merchantExt)).getResponse().getStatus()).isEqualTo(201);

		String key404 = "free-404-" + UUID.randomUUID();
		assertThat(postPayment(key404, """
				{"buyerAccountId":"missing-%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(UUID.randomUUID(), merchantExt)).getResponse().getStatus()).isEqualTo(404);
		assertThat(postPayment(key404, """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(buyerExt, merchantExt)).getResponse().getStatus()).isEqualTo(201);

		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(2000L);
	}

	private MvcResult postPayment(String key, String body) throws Exception {
		return mockMvc.perform(post("/payments")
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andReturn();
	}

	private void assertConflict(String key, String body) throws Exception {
		MvcResult result = postPayment(key, body);
		assertThat(result.getResponse().getStatus()).isEqualTo(409);
		assertThat(result.getResponse().getContentType()).contains("application/problem+json");
		assertThat(result.getResponse().getContentAsString())
				.contains("\"code\":\"IDEMPOTENCY_KEY_CONFLICT\"")
				.doesNotContain("transactionId", "transactionStatus");
	}

	private long singleTransactionIdByKey(String key) throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT id FROM transactions WHERE idempotency_key = ?")) {
			ps.setString(1, key);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				long id = rs.getLong(1);
				assertThat(rs.next()).isFalse();
				return id;
			}
		}
	}

	private int countLedgerByTransactionId(long transactionId) throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT COUNT(*) FROM ledger_entries WHERE transaction_id = ?")) {
			ps.setLong(1, transactionId);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				return rs.getInt(1);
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
}
