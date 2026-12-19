package dev.pedrolucazx.aetherpay.accounting.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.service.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.service.AccountService;
import dev.pedrolucazx.aetherpay.accounting.service.AccountView;
import dev.pedrolucazx.aetherpay.accounting.service.EntryType;
import dev.pedrolucazx.aetherpay.accounting.service.LedgerEntryView;
import dev.pedrolucazx.aetherpay.accounting.service.LedgerPage;
import dev.pedrolucazx.aetherpay.accounting.service.OperationType;

@WebMvcTest(AccountController.class)
class AccountControllerWebTest {

	@Autowired MockMvc mockMvc;

	@MockitoBean AccountService accountService;

	private static AccountView view(boolean created) {
		return new AccountView("acc-cartao-001", "cli-123", AccountKind.CREDIT_CARD, "ACTIVE",
				null, 500000L, 0L, 0L, 10, 20, created);
	}

	private static void assertProblem(MvcResult result, int status, String code) throws Exception {
		assertThat(result.getResponse().getStatus()).isEqualTo(status);
		assertThat(result.getResponse().getContentType()).contains("application/problem+json");
		String body = result.getResponse().getContentAsString();
		assertThat(body).contains("\"code\":\"" + code + "\"");
		assertThat(body).contains("\"status\":" + status);
		assertThat(body).doesNotContain("SQL", "Exception", "java.", "at dev.pedrolucazx");
	}

	@Test
	void postContaNovaRetorna201ComLocationECorpoDoContrato() throws Exception {
		when(accountService.create(any())).thenReturn(view(true));

		MvcResult result = mockMvc.perform(post("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "externalId": "acc-cartao-001",
						  "ownerExternalId": "cli-123",
						  "kind": "CREDIT_CARD",
						  "creditLimitCents": 500000,
						  "statementClosingDay": 10,
						  "statementDueDay": 20
						}
						"""))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", "/accounts/acc-cartao-001"))
				.andExpect(jsonPath("$.externalId").value("acc-cartao-001"))
				.andExpect(jsonPath("$.ownerExternalId").value("cli-123"))
				.andExpect(jsonPath("$.kind").value("CREDIT_CARD"))
				.andExpect(jsonPath("$.status").value("ACTIVE"))
				.andExpect(jsonPath("$.availableBalanceCents").value(nullValue()))
				.andExpect(jsonPath("$.creditLimitCents").value(500000))
				.andExpect(jsonPath("$.creditUsedCents").value(0))
				.andExpect(jsonPath("$.creditReservedCents").value(0))
				.andExpect(jsonPath("$.statementClosingDay").value(10))
				.andExpect(jsonPath("$.statementDueDay").value(20))
				.andReturn();

		assertThat(result.getResponse().getContentType()).contains("application/json");
		assertThat(result.getResponse().getContentAsString()).doesNotContain("created");
	}

	@Test
	void postContaJaExistenteRetorna200SemLocation() throws Exception {
		when(accountService.create(any())).thenReturn(view(false));

		MvcResult result = mockMvc.perform(post("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "externalId": "acc-cartao-001",
						  "ownerExternalId": "cli-123",
						  "kind": "CREDIT_CARD",
						  "creditLimitCents": 500000,
						  "statementClosingDay": 10,
						  "statementDueDay": 20
						}
						"""))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.externalId").value("acc-cartao-001"))
				.andReturn();

		assertThat(result.getResponse().getHeader("Location")).isNull();
	}

	@Test
	void postPayloadDivergenteRetorna409ProblemDetailsComCode() throws Exception {
		when(accountService.create(any())).thenThrow(new AccountingException(
				ErrorCode.EXTERNAL_ID_CONFLICT, "Já existe conta com este externalId e dados diferentes."));

		MvcResult result = mockMvc.perform(post("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"externalId":"acc-1","ownerExternalId":"cli-1","kind":"CHECKING"}
						"""))
				.andReturn();

		assertProblem(result, 409, "EXTERNAL_ID_CONFLICT");
		assertThat(result.getResponse().getContentAsString())
				.contains("\"detail\":\"Já existe conta com este externalId e dados diferentes.\"");
	}

	@Test
	void postKindSystemRetorna400ValidationError() throws Exception {
		when(accountService.create(any())).thenThrow(new AccountingException(
				ErrorCode.VALIDATION_ERROR, "Conta SYSTEM não pode ser criada por esta rota."));

		MvcResult result = mockMvc.perform(post("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"externalId":"acc-sys","ownerExternalId":"cli-1","kind":"SYSTEM"}
						"""))
				.andReturn();

		assertProblem(result, 400, "VALIDATION_ERROR");
	}

	@Test
	void postJsonMalformadoRetorna400ValidationError() throws Exception {
		MvcResult result = mockMvc.perform(post("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"externalId\": "))
				.andReturn();

		assertProblem(result, 400, "VALIDATION_ERROR");
	}

	@Test
	void postKindDesconhecidoRetorna400ValidationError() throws Exception {
		MvcResult result = mockMvc.perform(post("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"externalId":"acc-1","ownerExternalId":"cli-1","kind":"INEXISTENTE"}
						"""))
				.andReturn();

		assertProblem(result, 400, "VALIDATION_ERROR");
	}

	@Test
	void postDiaForaDe1a28OuLimiteNegativoRetorna400ValidationError() throws Exception {
		doThrow(new AccountingException(ErrorCode.VALIDATION_ERROR,
				"Dias de fechamento e vencimento devem estar entre 1 e 28.")).when(accountService).create(any());

		MvcResult diaInvalido = mockMvc.perform(post("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"externalId":"acc-1","ownerExternalId":"cli-1","kind":"CREDIT_CARD",
						 "creditLimitCents":1000,"statementClosingDay":29,"statementDueDay":20}
						"""))
				.andReturn();
		assertProblem(diaInvalido, 400, "VALIDATION_ERROR");

		doThrow(new AccountingException(ErrorCode.VALIDATION_ERROR,
				"Limite do cartão deve ser informado e não negativo.")).when(accountService).create(any());
		MvcResult limiteNegativo = mockMvc.perform(post("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"externalId":"acc-1","ownerExternalId":"cli-1","kind":"CREDIT_CARD",
						 "creditLimitCents":-1,"statementClosingDay":10,"statementDueDay":20}
						"""))
				.andReturn();
		assertProblem(limiteNegativo, 400, "VALIDATION_ERROR");
	}

	@Test
	void detailDoProblemDetailNaoVazaDetalheInterno() throws Exception {
		when(accountService.create(any())).thenThrow(new AccountingException(
				ErrorCode.EXTERNAL_ID_CONFLICT, "Já existe conta com este externalId e dados diferentes."));

		mockMvc.perform(post("/accounts")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"externalId":"acc-1","ownerExternalId":"cli-1","kind":"CHECKING"}
						"""))
				.andExpect(status().isConflict())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").exists())
				.andExpect(jsonPath("$.title").isNotEmpty())
				.andExpect(jsonPath("$.detail").isNotEmpty())
				.andExpect(jsonPath("$.code").value("EXTERNAL_ID_CONFLICT"));
	}

	private static LedgerEntryView entry(String suffix, long amount, long after) {
		return new LedgerEntryView("uuid-" + suffix, "post-" + suffix, "evt-" + suffix + ":c",
				EntryType.CREDIT, OperationType.PIX_RECEIPT, amount, after, "Recebimento Pix",
				LocalDateTime.of(2026, 12, 19, 12, 0, 0));
	}

	@Test
	void getContaRetorna200ComCorpoDoContrato() throws Exception {
		when(accountService.get("acc-cartao-001")).thenReturn(view(false));

		MvcResult result = mockMvc.perform(get("/accounts/acc-cartao-001"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.externalId").value("acc-cartao-001"))
				.andExpect(jsonPath("$.ownerExternalId").value("cli-123"))
				.andExpect(jsonPath("$.kind").value("CREDIT_CARD"))
				.andExpect(jsonPath("$.status").value("ACTIVE"))
				.andExpect(jsonPath("$.availableBalanceCents").value(nullValue()))
				.andExpect(jsonPath("$.creditLimitCents").value(500000))
				.andExpect(jsonPath("$.creditUsedCents").value(0))
				.andExpect(jsonPath("$.creditReservedCents").value(0))
				.andExpect(jsonPath("$.statementClosingDay").value(10))
				.andExpect(jsonPath("$.statementDueDay").value(20))
				.andReturn();

		assertThat(result.getResponse().getContentAsString()).doesNotContain("created", "\"id\"");
	}

	@Test
	void getContaInexistenteRetorna404AccountNotFoundSemDetalheInterno() throws Exception {
		when(accountService.get("desconhecida")).thenThrow(new AccountingException(
				ErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente."));

		MvcResult result = mockMvc.perform(get("/accounts/desconhecida")).andReturn();
		assertProblem(result, 404, "ACCOUNT_NOT_FOUND");
		assertThat(result.getResponse().getContentAsString()).doesNotContain("desconhecida");
	}

	@Test
	void getExtratoRetorna200ComPaginacaoECamposDoContrato() throws Exception {
		when(accountService.ledger("acc-1", 0, 50)).thenReturn(new LedgerPage(
				List.of(entry("1", 1050L, 1050L)), 0, 50, false));

		MvcResult result = mockMvc.perform(get("/accounts/acc-1/ledger"))
				.andExpect(status().isOk())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
				.andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].entryUuid").value("uuid-1"))
				.andExpect(jsonPath("$.items[0].postingId").value("post-1"))
				.andExpect(jsonPath("$.items[0].postingKey").value("evt-1:c"))
				.andExpect(jsonPath("$.items[0].entryType").value("CREDIT"))
				.andExpect(jsonPath("$.items[0].operationType").value("PIX_RECEIPT"))
				.andExpect(jsonPath("$.items[0].amountCents").value(1050))
				.andExpect(jsonPath("$.items[0].balanceAfterCents").value(1050))
				.andExpect(jsonPath("$.items[0].description").value("Recebimento Pix"))
				.andExpect(jsonPath("$.items[0].createdAt").value("2026-12-19T12:00:00Z"))
				.andExpect(jsonPath("$.page").value(0))
				.andExpect(jsonPath("$.size").value(50))
				.andExpect(jsonPath("$.hasNext").value(false))
				.andReturn();

		verify(accountService).ledger("acc-1", 0, 50);
		String body = result.getResponse().getContentAsString();
		assertThat(body).doesNotContain("transactionId", "pixReceiptId", "transaction_id",
				"pix_receipt_id", "\"accountId\"", "\"id\"");
	}

	@Test
	void getExtratoComPageESizeEncaminhaParametros() throws Exception {
		when(accountService.ledger("acc-1", 2, 10)).thenReturn(new LedgerPage(List.of(), 2, 10, false));

		mockMvc.perform(get("/accounts/acc-1/ledger").param("page", "2").param("size", "10"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(0))
				.andExpect(jsonPath("$.page").value(2))
				.andExpect(jsonPath("$.size").value(10))
				.andExpect(jsonPath("$.hasNext").value(false));

		verify(accountService).ledger("acc-1", 2, 10);
	}

	@Test
	void getExtratoComParametrosInvalidosRetorna400ValidationError() throws Exception {
		doThrow(new AccountingException(ErrorCode.VALIDATION_ERROR, "page deve ser maior ou igual a 0."))
				.when(accountService).ledger("acc-1", -1, 50);
		MvcResult pageNegativa = mockMvc.perform(get("/accounts/acc-1/ledger").param("page", "-1"))
				.andReturn();
		assertProblem(pageNegativa, 400, "VALIDATION_ERROR");

		doThrow(new AccountingException(ErrorCode.VALIDATION_ERROR, "page deve estar entre 0 e 10000."))
				.when(accountService).ledger("acc-1", 10_001, 50);
		MvcResult pageExcessiva = mockMvc.perform(get("/accounts/acc-1/ledger").param("page", "10001"))
				.andReturn();
		assertProblem(pageExcessiva, 400, "VALIDATION_ERROR");

		doThrow(new AccountingException(ErrorCode.VALIDATION_ERROR, "size deve estar entre 1 e 200."))
				.when(accountService).ledger("acc-1", 0, 0);
		MvcResult sizeZero = mockMvc.perform(get("/accounts/acc-1/ledger").param("size", "0"))
				.andReturn();
		assertProblem(sizeZero, 400, "VALIDATION_ERROR");

		doThrow(new AccountingException(ErrorCode.VALIDATION_ERROR, "size deve estar entre 1 e 200."))
				.when(accountService).ledger("acc-1", 0, 201);
		MvcResult sizeExcessivo = mockMvc.perform(get("/accounts/acc-1/ledger").param("size", "201"))
				.andReturn();
		assertProblem(sizeExcessivo, 400, "VALIDATION_ERROR");

		MvcResult pageNaoNumerica = mockMvc.perform(get("/accounts/acc-1/ledger").param("page", "abc"))
				.andReturn();
		assertProblem(pageNaoNumerica, 400, "VALIDATION_ERROR");

		MvcResult sizeNaoNumerico = mockMvc.perform(get("/accounts/acc-1/ledger").param("size", "xyz"))
				.andReturn();
		assertProblem(sizeNaoNumerico, 400, "VALIDATION_ERROR");
	}

	@Test
	void getExtratoDeContaInexistenteRetorna404AccountNotFound() throws Exception {
		when(accountService.ledger("desconhecida", 0, 50)).thenThrow(new AccountingException(
				ErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente."));

		MvcResult result = mockMvc.perform(get("/accounts/desconhecida/ledger")).andReturn();
		assertProblem(result, 404, "ACCOUNT_NOT_FOUND");
	}

	@Test
	void metodoNaoSuportadoRetorna405ProblemDetails() throws Exception {
		MvcResult result = mockMvc.perform(put("/accounts/acc-1")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andReturn();

		assertProblem(result, 405, "VALIDATION_ERROR");
	}

	@Test
	void contentTypeNaoSuportadoRetorna415ProblemDetails() throws Exception {
		MvcResult result = mockMvc.perform(post("/accounts")
				.contentType(MediaType.TEXT_PLAIN)
				.content("externalId=acc-1"))
				.andReturn();

		assertProblem(result, 415, "VALIDATION_ERROR");
	}

	@Test
	void todosOsCodigosDeNegocio422RetornamProblemDetailsComCode() throws Exception {
		List<ErrorCode> codes = List.of(
				ErrorCode.UNBALANCED_POSTING,
				ErrorCode.INVALID_POSTING,
				ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT,
				ErrorCode.CREDIT_EXCEEDS_USED,
				ErrorCode.ACCOUNT_NOT_ACTIVE,
				ErrorCode.AMOUNT_OVERFLOW);
		assertThat(codes).hasSize(6);
		for (ErrorCode code : codes) {
			doThrow(new AccountingException(code, "erro de domínio")).when(accountService).create(any());

			MvcResult result = mockMvc.perform(post("/accounts")
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{"externalId":"acc-1","ownerExternalId":"cli-1","kind":"CHECKING"}
							"""))
					.andReturn();

			assertProblem(result, 422, code.name());
		}
	}

	@Test
	void numeroDecimalEmCampoInteiroRetorna400SemChamarServico() throws Exception {
		for (String body : List.of(
				"{\"externalId\":\"acc-1\",\"ownerExternalId\":\"cli-1\",\"kind\":\"CREDIT_CARD\","
						+ "\"creditLimitCents\":10.50,\"statementClosingDay\":10,\"statementDueDay\":20}",
				"{\"externalId\":\"acc-1\",\"ownerExternalId\":\"cli-1\",\"kind\":\"CREDIT_CARD\","
						+ "\"creditLimitCents\":1050,\"statementClosingDay\":10.7,\"statementDueDay\":20}")) {
			MvcResult result = mockMvc.perform(post("/accounts")
					.contentType(MediaType.APPLICATION_JSON)
					.content(body))
					.andReturn();
			assertProblem(result, 400, "VALIDATION_ERROR");
		}
		org.mockito.Mockito.verifyNoInteractions(accountService);
	}
}
