package dev.pedrolucazx.aetherpay.accounting.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
}
