package dev.pedrolucazx.aetherpay.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PaymentConcurrencyIT extends MySqlIntegrationIT {
	@Autowired MockMvc mockMvc;
	@Autowired DataSource dataSource;
	@Autowired JsonMapper jsonMapper;

	@Test
	void oitoThreadsMesmaChaveSaldoInsuficienteSemDeadlockESem5xx(CapturedOutput output) throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 1000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String key = "conc-rej-" + UUID.randomUUID();
		String body = """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":2500,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyerId), externalIdOf(merchantId));

		List<MvcResult> results = runConcurrentSameRequest(8, key, body);

		assertThat(results).hasSize(8);
		assertThat(results).allSatisfy(r -> assertThat(r.getResponse().getStatus()).isEqualTo(422));
		JsonNode first = jsonMapper.readTree(results.get(0).getResponse().getContentAsString());
		assertThat(first.get("code").asString()).isEqualTo("INSUFFICIENT_FUNDS_OR_LIMIT");
		assertThat(first.get("transactionStatus").asString()).isEqualTo("REJECTED");
		for (MvcResult r : results) {
			assertThat(jsonMapper.readTree(r.getResponse().getContentAsString())).isEqualTo(first);
		}

		assertThat(output.getAll()).contains(first.get("transactionId").asString()).doesNotContain(key);
		long txId = singleRejectedTransactionIdByKey(key);
		assertThat(countLedgerByTransactionId(txId)).isZero();
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(1000L);
	}

	@Test
	void oitoThreadsMesmaChaveSaldoSuficienteUmUnicoDebito(CapturedOutput output) throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 5000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String key = "conc-cap-" + UUID.randomUUID();
		String body = """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":2000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyerId), externalIdOf(merchantId));

		List<MvcResult> results = runConcurrentSameRequest(8, key, body);

		assertThat(results).hasSize(8);
		assertThat(results).allSatisfy(r -> assertThat(r.getResponse().getStatus()).isEqualTo(201));
		JsonNode first = jsonMapper.readTree(results.get(0).getResponse().getContentAsString());
		assertThat(first.get("transactionStatus").asString()).isEqualTo("CAPTURED");
		for (MvcResult r : results) {
			assertThat(jsonMapper.readTree(r.getResponse().getContentAsString())).isEqualTo(first);
		}

		assertThat(output.getAll()).contains(first.get("transactionId").asString()).doesNotContain(key);
		long txId = singleCapturedTransactionIdByKey(key);
		assertThat(countLedgerByTransactionId(txId)).isEqualTo(2);
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(3000L);
	}

	@Test
	void mesmaChaveComDoisCompradoresAoMesmoTempoUmResultadoEUm409() throws Exception {
		long buyer1 = newAccount(AccountKind.CHECKING);
		creditChecking(buyer1, 5000L);
		long buyer2 = newAccount(AccountKind.CHECKING);
		creditChecking(buyer2, 5000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String merchantExt = externalIdOf(merchantId);
		String key = "conc-two-buyers-" + UUID.randomUUID();

		String body1 = """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":2000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyer1), merchantExt);
		String body2 = """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":2000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyer2), merchantExt);

		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch ready = new CountDownLatch(2);
		CountDownLatch start = new CountDownLatch(1);
		try {
			Future<MvcResult> f1 = pool.submit(() -> {
				ready.countDown();
				start.await();
				return postPayment(key, body1);
			});
			Future<MvcResult> f2 = pool.submit(() -> {
				ready.countDown();
				start.await();
				return postPayment(key, body2);
			});
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();

			MvcResult r1 = f1.get(30, TimeUnit.SECONDS);
			MvcResult r2 = f2.get(30, TimeUnit.SECONDS);
			List<Integer> statuses = List.of(r1.getResponse().getStatus(), r2.getResponse().getStatus());
			assertThat(statuses).containsExactlyInAnyOrder(201, 409);
			MvcResult conflict = r1.getResponse().getStatus() == 409 ? r1 : r2;
			assertThat(conflict.getResponse().getContentAsString()).contains("\"code\":\"IDEMPOTENCY_KEY_CONFLICT\"");
		} finally {
			pool.shutdownNow();
		}

		singleCapturedTransactionIdByKey(key);
		long totalBalance = balanceMapper.findByAccountId(buyer1).availableCents()
				+ balanceMapper.findByAccountId(buyer2).availableCents();
		assertThat(totalBalance).isEqualTo(8000L);
	}

	@Test
	void saldo5000ComDoisPagamentosSimultaneosDe3000EmVinteRodadas() throws Exception {
		long merchantId = newAccount(AccountKind.MERCHANT);
		String merchantExt = externalIdOf(merchantId);

		for (int round = 0; round < 20; round++) {
			long buyerId = newAccount(AccountKind.CHECKING);
			creditChecking(buyerId, 5000L);
			String buyerExt = externalIdOf(buyerId);
			String key1 = "race-" + round + "-a-" + UUID.randomUUID();
			String key2 = "race-" + round + "-b-" + UUID.randomUUID();
			String body = """
					{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":3000,"paymentMethod":"DEBIT_CARD"}
					""".formatted(buyerExt, merchantExt);

			ExecutorService pool = Executors.newFixedThreadPool(2);
			CountDownLatch ready = new CountDownLatch(2);
			CountDownLatch start = new CountDownLatch(1);
			try {
				Future<MvcResult> f1 = pool.submit(() -> {
					ready.countDown();
					start.await();
					return postPayment(key1, body);
				});
				Future<MvcResult> f2 = pool.submit(() -> {
					ready.countDown();
					start.await();
					return postPayment(key2, body);
				});
				assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
				start.countDown();

				MvcResult r1 = f1.get(30, TimeUnit.SECONDS);
				MvcResult r2 = f2.get(30, TimeUnit.SECONDS);
				List<Integer> statuses = List.of(r1.getResponse().getStatus(), r2.getResponse().getStatus());
				assertThat(statuses).as("rodada %d", round).containsExactlyInAnyOrder(201, 422);
				MvcResult rejected = r1.getResponse().getStatus() == 422 ? r1 : r2;
				String rejectedKey = rejected == r1 ? key1 : key2;
				assertRegisteredRejection(rejected, rejectedKey);
			} finally {
				pool.shutdownNow();
			}

			assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(2000L);
		}
	}

	@Test
	void variosCompradoresEmParaleloSemDeadlockESaldoIgualAoLedger() throws Exception {
		long[] buyers = new long[4];
		for (int i = 0; i < buyers.length; i++) {
			buyers[i] = newAccount(AccountKind.CHECKING);
			creditChecking(buyers[i], 3000L);
		}
		long merchant1 = newAccount(AccountKind.MERCHANT);
		long merchant2 = newAccount(AccountKind.MERCHANT);

		int totalRequests = 12;
		ExecutorService pool = Executors.newFixedThreadPool(totalRequests);
		CountDownLatch ready = new CountDownLatch(totalRequests);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<MvcResult>> futures = new ArrayList<>();
		List<String> keys = new ArrayList<>();
		int captured = 0;
		try {
			for (int i = 0; i < totalRequests; i++) {
				long buyerId = buyers[i % buyers.length];
				long merchantId = (i % 2 == 0) ? merchant1 : merchant2;
				String key = "multi-" + i + "-" + UUID.randomUUID();
				keys.add(key);
				String body = """
						{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1500,"paymentMethod":"DEBIT_CARD"}
						""".formatted(externalIdOf(buyerId), externalIdOf(merchantId));
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					return postPayment(key, body);
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();

			for (int i = 0; i < totalRequests; i++) {
				MvcResult result = futures.get(i).get(30, TimeUnit.SECONDS);
				if (result.getResponse().getStatus() == 201) {
					singleCapturedTransactionIdByKey(keys.get(i));
					captured++;
				} else {
					assertThat(result.getResponse().getStatus()).isEqualTo(422);
					assertRegisteredRejection(result, keys.get(i));
				}
			}
			assertThat(captured).isEqualTo(8);
		} finally {
			pool.shutdownNow();
		}

		for (long buyerId : buyers) {
			assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isZero();
		}

		try (Connection connection = dataSource.getConnection()) {
			try (Statement st = connection.createStatement();
					ResultSet rs = st.executeQuery(
							"SELECT a.id FROM accounts a JOIN balance_records b ON b.account_id = a.id "
									+ "WHERE a.kind = 'CHECKING' AND b.available_balance < 0")) {
				assertThat(rs.next()).isFalse();
			}
			try (Statement st = connection.createStatement();
					ResultSet rs = st.executeQuery(
							"SELECT posting_id FROM ledger_entries GROUP BY posting_id HAVING "
									+ "SUM(CASE WHEN entry_type = 'DEBIT' THEN amount_cents ELSE 0 END) <> "
									+ "SUM(CASE WHEN entry_type = 'CREDIT' THEN amount_cents ELSE 0 END)")) {
				assertThat(rs.next()).isFalse();
			}
			try (Statement st = connection.createStatement();
					ResultSet rs = st.executeQuery(
							"SELECT a.external_id, a.kind, b.available_balance, b.credit_used, "
									+ "COALESCE(SUM(CASE WHEN l.entry_type = 'DEBIT' THEN l.amount_cents ELSE 0 END), 0) AS debits, "
									+ "COALESCE(SUM(CASE WHEN l.entry_type = 'CREDIT' THEN l.amount_cents ELSE 0 END), 0) AS credits "
									+ "FROM accounts a JOIN balance_records b ON b.account_id = a.id "
									+ "LEFT JOIN ledger_entries l ON l.account_id = a.id "
									+ "GROUP BY a.id, a.external_id, a.kind, b.available_balance, b.credit_used")) {
				int checked = 0;
				while (rs.next()) {
					checked++;
					String kind = rs.getString("kind");
					long available = rs.getLong("available_balance");
					long used = rs.getLong("credit_used");
					long debits = rs.getLong("debits");
					long credits = rs.getLong("credits");
					if ("CREDIT_CARD".equals(kind)) {
						assertThat(used).isEqualTo(debits - credits);
					} else {
						assertThat(available).isEqualTo(credits - debits);
					}
				}
				assertThat(checked).isGreaterThanOrEqualTo(10);
			}
		}
	}

	@Test
	void lockRetidoGera503SemGravarERepetirComMesmaChaveCapturaAposLiberar() throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 2000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String key = "lock-timeout-" + UUID.randomUUID();
		String body = """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyerId), externalIdOf(merchantId));

		try (Connection holder = dataSource.getConnection()) {
			holder.setAutoCommit(false);
			try (PreparedStatement ps = holder.prepareStatement(
					"SELECT account_id FROM balance_records WHERE account_id = ? FOR UPDATE")) {
				ps.setLong(1, buyerId);
				try (ResultSet rs = ps.executeQuery()) {
					assertThat(rs.next()).isTrue();
				}
			}

			MvcResult timeoutResult = postPayment(key, body);
			assertThat(timeoutResult.getResponse().getStatus()).isEqualTo(503);
			assertThat(timeoutResult.getResponse().getContentType()).contains("application/problem+json");
			assertThat(timeoutResult.getResponse().getContentAsString())
					.contains("\"code\":\"SERVICE_UNAVAILABLE\"");
			holder.rollback();
		}

		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT COUNT(*) FROM transactions WHERE idempotency_key = ?")) {
			ps.setString(1, key);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				assertThat(rs.getInt(1)).isZero();
			}
		}
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(2000L);

		MvcResult retryResult = postPayment(key, body);
		assertThat(retryResult.getResponse().getStatus()).isEqualTo(201);
		singleCapturedTransactionIdByKey(key);
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(1000L);
	}

	@Test
	void conexaoDerrubadaNoMeioDaTransacaoGera503ERepetirComMesmaChaveCaptura() throws Exception {
		long buyerId = newAccount(AccountKind.CHECKING);
		creditChecking(buyerId, 2000L);
		long merchantId = newAccount(AccountKind.MERCHANT);
		String key = "killed-" + UUID.randomUUID();
		String body = """
				{"buyerAccountId":"%s","merchantAccountId":"%s","amountCents":1000,"paymentMethod":"DEBIT_CARD"}
				""".formatted(externalIdOf(buyerId), externalIdOf(merchantId));

		ExecutorService pool = Executors.newSingleThreadExecutor();
		try (Connection holder = dataSource.getConnection()) {
			holder.setAutoCommit(false);
			try (PreparedStatement ps = holder.prepareStatement(
					"SELECT account_id FROM balance_records WHERE account_id = ? FOR UPDATE")) {
				ps.setLong(1, buyerId);
				ps.executeQuery();
			}
			Future<MvcResult> payment = pool.submit(() -> postPayment(key, body));
			killConnectionWaitingForLock();

			MvcResult result = payment.get(30, TimeUnit.SECONDS);
			assertThat(result.getResponse().getContentAsString()).contains("\"code\":\"SERVICE_UNAVAILABLE\"");
			assertThat(result.getResponse().getStatus()).isEqualTo(503);
			holder.rollback();
		} finally {
			pool.shutdownNow();
		}

		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(2000L);
		assertThat(postPayment(key, body).getResponse().getStatus()).isEqualTo(201);
		singleCapturedTransactionIdByKey(key);
		assertThat(balanceMapper.findByAccountId(buyerId).availableCents()).isEqualTo(1000L);
	}

	private void killConnectionWaitingForLock() throws Exception {
		long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2500);
		try (Connection connection = dataSource.getConnection();
				Statement st = connection.createStatement()) {
			while (System.nanoTime() < deadline) {
				long threadId = 0;
				try (ResultSet rs = st.executeQuery("SELECT trx_mysql_thread_id "
						+ "FROM information_schema.innodb_trx WHERE trx_state = 'LOCK WAIT'")) {
					if (rs.next()) {
						threadId = rs.getLong(1);
					}
				}
				if (threadId != 0) {
					st.execute("KILL " + threadId);
					return;
				}
				// o InnoDB só atualiza innodb_trx após 100 ms sem leitura
				Thread.sleep(200);
			}
		}
		throw new AssertionError("Nenhuma conexão ficou esperando o lock.");
	}

	private void assertRegisteredRejection(MvcResult result, String key) throws Exception {
		JsonNode json = jsonMapper.readTree(result.getResponse().getContentAsString());
		assertThat(json.get("code").asString()).isEqualTo("INSUFFICIENT_FUNDS_OR_LIMIT");
		assertThat(json.path("transactionStatus").asString("ausente")).isEqualTo("REJECTED");
		long txId = singleRejectedTransactionIdByKey(key);
		assertThat(json.get("transactionId").asString()).isEqualTo(uuidOf(txId));
		assertThat(countLedgerByTransactionId(txId)).isZero();
	}

	private String uuidOf(long transactionId) throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT transaction_uuid FROM transactions WHERE id = ?")) {
			ps.setLong(1, transactionId);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				return rs.getString(1);
			}
		}
	}

	private List<MvcResult> runConcurrentSameRequest(int threads, String key, String body) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<MvcResult>> futures = new ArrayList<>();
		try {
			for (int i = 0; i < threads; i++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					return postPayment(key, body);
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<MvcResult> results = new ArrayList<>();
			for (Future<MvcResult> future : futures) {
				results.add(future.get(30, TimeUnit.SECONDS));
			}
			return results;
		} finally {
			pool.shutdownNow();
		}
	}

	private MvcResult postPayment(String key, String body) throws Exception {
		return mockMvc.perform(post("/payments")
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
				.andReturn();
	}

	private long singleCapturedTransactionIdByKey(String key) throws Exception {
		return singleTransactionIdByKeyAndStatus(key, "CAPTURED");
	}

	private long singleRejectedTransactionIdByKey(String key) throws Exception {
		return singleTransactionIdByKeyAndStatus(key, "REJECTED");
	}

	private long singleTransactionIdByKeyAndStatus(String key, String expectedStatus) throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT id, status FROM transactions WHERE idempotency_key = ?")) {
			ps.setString(1, key);
			try (ResultSet rs = ps.executeQuery()) {
				assertThat(rs.next()).isTrue();
				long id = rs.getLong("id");
				assertThat(rs.getString("status")).isEqualTo(expectedStatus);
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
}
