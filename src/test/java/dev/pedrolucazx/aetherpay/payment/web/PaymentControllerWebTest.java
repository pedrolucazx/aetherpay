package dev.pedrolucazx.aetherpay.payment.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mybatis.spring.MyBatisSystemException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.core.env.Environment;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.UnexpectedRollbackException;

import dev.pedrolucazx.aetherpay.payment.domain.PaymentErrorCode;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentMethod;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentRejectedException;
import dev.pedrolucazx.aetherpay.payment.domain.Transaction;
import dev.pedrolucazx.aetherpay.payment.domain.TransactionStatus;
import dev.pedrolucazx.aetherpay.payment.service.PayCommand;
import dev.pedrolucazx.aetherpay.payment.service.PaymentService;

@WebMvcTest(PaymentController.class)
@ExtendWith(OutputCaptureExtension.class)
class PaymentControllerWebTest {
	@Autowired MockMvc mockMvc;

	@Autowired Environment environment;

	@MockitoBean PaymentService paymentService;

	private static Transaction capturedTx(String key) {
		return new Transaction(
				42L,
				"0b6f3c1e-6d0e-4b43-9a55-0f1f7f1f2a10",
				key,
				10L,
				20L,
				PaymentMethod.DEBIT_CARD,
				1,
				TransactionStatus.CAPTURED,
				null,
				2000L,
				2000L,
				LocalDateTime.of(2026, 12, 22, 12, 0, 0));
	}

	private static void assertProblem(MvcResult result, int status, String code) throws Exception {
		assertThat(result.getResponse().getStatus()).isEqualTo(status);
		assertThat(result.getResponse().getContentType()).contains("application/problem+json");
		String body = result.getResponse().getContentAsString();
		assertThat(body).contains("\"code\":\"" + code + "\"");
		assertThat(body).contains("\"status\":" + status);
		assertThat(body).doesNotContain("transactionId", "SQL", "Exception", "java.", "at dev.pedrolucazx");
	}

	@Test
	void postDebitoCapturaRetorna201SemLocationEInstallmentsAusenteEquivaleA1() throws Exception {
		when(paymentService.pay(any())).thenReturn(capturedTx("pedido-2026-0001"));

		MvcResult result = mockMvc.perform(post("/payments")
				.header("Idempotency-Key", "pedido-2026-0001")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "buyerAccountId": "acc-comprador-001",
						  "merchantAccountId": "acc-lojista-001",
						  "amountCents": 2000,
						  "paymentMethod": "DEBIT_CARD"
						}
						"""))
				.andExpect(status().isCreated())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.transactionId").value("0b6f3c1e-6d0e-4b43-9a55-0f1f7f1f2a10"))
				.andExpect(jsonPath("$.transactionStatus").value("CAPTURED"))
				.andExpect(jsonPath("$.buyerAccountId").value("acc-comprador-001"))
				.andExpect(jsonPath("$.merchantAccountId").value("acc-lojista-001"))
				.andExpect(jsonPath("$.paymentMethod").value("DEBIT_CARD"))
				.andExpect(jsonPath("$.installments").value(1))
				.andExpect(jsonPath("$.amountCents").value(2000))
				.andExpect(jsonPath("$.capturedAmountCents").value(2000))
				.andExpect(jsonPath("$.capturedAt").value("2026-12-22T12:00:00Z"))
				.andReturn();

		assertThat(result.getResponse().getHeader("Location")).isNull();
		assertThat(result.getResponse().getContentAsString()).doesNotContain("\"id\"", "sourceAccountId", "targetAccountId");
		verify(paymentService).pay(new PayCommand(
				"pedido-2026-0001", "acc-comprador-001", "acc-lojista-001", 2000L, PaymentMethod.DEBIT_CARD, 1));
	}

	@Test
	void chavesDe1E128CaracteresSaoAceitas() throws Exception {
		for (String key : List.of("k", "a".repeat(128))) {
			when(paymentService.pay(any())).thenReturn(capturedTx(key));
			mockMvc.perform(post("/payments")
					.header("Idempotency-Key", key)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"buyerAccountId":"b","merchantAccountId":"m","amountCents":100,"paymentMethod":"DEBIT_CARD"}
							"""))
					.andExpect(status().isCreated());
		}
	}

	@Test
	void entradasInvalidasRetornam400ValidationErrorSemChamarServico() throws Exception {
		MvcResult missingHeader = mockMvc.perform(post("/payments")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"buyerAccountId":"b","merchantAccountId":"m","amountCents":100,"paymentMethod":"DEBIT_CARD"}
						"""))
				.andReturn();
		assertProblem(missingHeader, 400, "VALIDATION_ERROR");

		for (String invalidKey : List.of("", " ", "com espaco", "chave ", "chave-ç", "a".repeat(129))) {
			MvcResult result = mockMvc.perform(post("/payments")
					.header("Idempotency-Key", invalidKey)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"buyerAccountId":"b","merchantAccountId":"m","amountCents":100,"paymentMethod":"DEBIT_CARD"}
							"""))
					.andReturn();
			assertProblem(result, 400, "VALIDATION_ERROR");
		}

		for (String invalidBody : List.of(
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"paymentMethod\":\"DEBIT_CARD\"}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":0,\"paymentMethod\":\"DEBIT_CARD\"}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":-10,\"paymentMethod\":\"DEBIT_CARD\"}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":10.50,\"paymentMethod\":\"DEBIT_CARD\"}",
				"{\"merchantAccountId\":\"m\",\"amountCents\":100,\"paymentMethod\":\"DEBIT_CARD\"}",
				"{\"buyerAccountId\":\"b\",\"amountCents\":100,\"paymentMethod\":\"DEBIT_CARD\"}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":100}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":100,\"paymentMethod\":\"PIX\"}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":100,\"paymentMethod\":\"CREDIT_CARD\"}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":100,\"paymentMethod\":\"BOLETO\"}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":100,\"paymentMethod\":\"DEBIT_CARD\",\"installments\":2}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":100,\"paymentMethod\":2}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":100,\"paymentMethod\":\"2\"}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":\"100\",\"paymentMethod\":\"DEBIT_CARD\"}",
				"{\"buyerAccountId\":\"b\",\"merchantAccountId\":\"m\",\"amountCents\":100,\"paymentMethod\":\"DEBIT_CARD\",\"installments\":\"\"}",
				"{\"buyerAccountId\":")) {
			MvcResult result = mockMvc.perform(post("/payments")
					.header("Idempotency-Key", "valid-key")
					.contentType(MediaType.APPLICATION_JSON)
					.content(invalidBody))
					.andReturn();
			assertProblem(result, 400, "VALIDATION_ERROR");
		}

		verifyNoInteractions(paymentService);
	}

	@Test
	void acceptIncompativelRetorna406SemProcessarPagamento() throws Exception {
		mockMvc.perform(post("/payments")
				.header("Idempotency-Key", "k-406")
				.accept(MediaType.TEXT_PLAIN)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"buyerAccountId":"b","merchantAccountId":"m","amountCents":100,"paymentMethod":"DEBIT_CARD"}
						"""))
				.andExpect(status().isNotAcceptable());

		verifyNoInteractions(paymentService);
	}

	@Test
	void logDeExcecaoResolvidaFicaDesligadoParaNaoExporOCorpo() {
		// devtools liga esta propriedade em spring-boot:run; o valor explícito prevalece
		assertThat(environment.getProperty("spring.mvc.log-resolved-exception")).isEqualTo("false");
	}

	@Test
	void falhasTransitoriasRetornam503ServiceUnavailable() throws Exception {
		List<RuntimeException> transients = List.of(
				new CannotAcquireLockException("Lock wait timeout exceeded"),
				new DataAccessResourceFailureException("Connection refused"),
				new RecoverableDataAccessException("Communications link failure"),
				new CannotCreateTransactionException("Could not open JDBC Connection"),
				new TransactionSystemException("JDBC rollback failed", new SQLException("Connection is closed")),
				new MyBatisSystemException(new CannotGetJdbcConnectionException("Pool exhausted", new SQLException())));

		for (RuntimeException ex : transients) {
			doThrow(ex).when(paymentService).pay(any());
			MvcResult result = mockMvc.perform(post("/payments")
					.header("Idempotency-Key", "k-503")
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"buyerAccountId":"b","merchantAccountId":"m","amountCents":100,"paymentMethod":"DEBIT_CARD"}
							"""))
					.andReturn();
			assertProblem(result, 503, "SERVICE_UNAVAILABLE");
		}
	}

	@Test
	void outrasFalhasTecnicasRetornam500InternalErrorESemChaveNoLog(CapturedOutput output) throws Exception {
		List<RuntimeException> internals = List.of(
				new DataIntegrityViolationException("constraint violation"),
				new DataAccessException("generic data error") { },
				new UnexpectedRollbackException("rollback-only"),
				new IllegalStateException("estado inconsistente"));

		for (RuntimeException ex : internals) {
			doThrow(ex).when(paymentService).pay(any());
			MvcResult result = mockMvc.perform(post("/payments")
					.header("Idempotency-Key", "k-500")
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"buyerAccountId":"b","merchantAccountId":"m","amountCents":100,"paymentMethod":"DEBIT_CARD"}
							"""))
					.andReturn();
			assertProblem(result, 500, "INTERNAL_ERROR");
		}

		String secretKey = "chave-secreta-vazamento-999";
		doThrow(new DuplicateKeyException(
				"Duplicate entry '" + secretKey + "' for key 'transactions.idempotency_key'"))
				.when(paymentService).pay(any());

		MvcResult dupResult = mockMvc.perform(post("/payments")
				.header("Idempotency-Key", secretKey)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"buyerAccountId":"b","merchantAccountId":"m","amountCents":100,"paymentMethod":"DEBIT_CARD"}
						"""))
				.andReturn();

		assertProblem(dupResult, 500, "INTERNAL_ERROR");
		assertThat(output.getOut() + output.getErr()).doesNotContain(secretKey);
	}

	@Test
	void recusaRetorna422ComTransactionIdETransactionStatusDoContrato() throws Exception {
		String txId = "5e0c2a0e-3a57-4b0e-8d0b-5a3f0c9d7e21";
		for (PaymentErrorCode code : List.of(
				PaymentErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT,
				PaymentErrorCode.ACCOUNT_NOT_ACTIVE)) {
			boolean insufficient = code == PaymentErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT;
			doThrow(new PaymentRejectedException(code, txId, TransactionStatus.REJECTED))
					.when(paymentService).pay(any());

			MvcResult result = mockMvc.perform(post("/payments")
					.header("Idempotency-Key", "k-reject-" + code.name())
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"buyerAccountId":"b","merchantAccountId":"m","amountCents":2500,"paymentMethod":"DEBIT_CARD"}
							"""))
					.andExpect(status().isUnprocessableContent())
					.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
					.andExpect(jsonPath("$.title").value(
							insufficient ? "Saldo ou limite insuficiente" : "Conta não ativa"))
					.andExpect(jsonPath("$.detail").value(insufficient
							? "Pagamento recusado: saldo insuficiente."
							: "Pagamento recusado: conta não ativa."))
					.andExpect(jsonPath("$.code").value(code.name()))
					.andExpect(jsonPath("$.transactionId").value(txId))
					.andExpect(jsonPath("$.transactionStatus").value("REJECTED"))
					.andReturn();

			assertThat(result.getResponse().getContentAsString())
					.doesNotContain("SQL", "Exception", "java.", "at dev.pedrolucazx");
		}
	}
}
