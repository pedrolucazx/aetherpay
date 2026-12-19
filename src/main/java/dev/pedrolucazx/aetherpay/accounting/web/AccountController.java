package dev.pedrolucazx.aetherpay.accounting.web;

import java.net.URI;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.pedrolucazx.aetherpay.accounting.service.AccountService;
import dev.pedrolucazx.aetherpay.accounting.service.AccountView;
import dev.pedrolucazx.aetherpay.accounting.service.CreateAccountCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/accounts")
@Tag(name = "Contas", description = "Plano de contas do módulo accounting")
public class AccountController {

	private final AccountService accountService;

	public AccountController(AccountService accountService) {
		this.accountService = accountService;
	}

	@PostMapping
	@Operation(summary = "Abre uma conta", description = "Cria CHECKING, CREDIT_CARD ou MERCHANT de forma idempotente por externalId.")
	public ResponseEntity<AccountResponse> create(@RequestBody CreateAccountRequest request) {
		AccountView view = accountService.create(new CreateAccountCommand(
				request.externalId(),
				request.ownerExternalId(),
				request.kind(),
				request.creditLimitCents(),
				request.statementClosingDay(),
				request.statementDueDay()));
		AccountResponse body = AccountResponse.from(view);
		if (view.created()) {
			return ResponseEntity.created(URI.create("/accounts/" + view.externalId())).body(body);
		}
		return ResponseEntity.ok(body);
	}

	@GetMapping("/{externalId}")
	@Operation(summary = "Consulta uma conta", description = "Busca uma conta pelo externalId, incluindo contas SYSTEM.")
	public AccountResponse get(@PathVariable String externalId) {
		return AccountResponse.from(accountService.get(externalId));
	}

	@GetMapping("/{externalId}/ledger")
	@Operation(summary = "Consulta o extrato da conta", description = "Lista as pernas do ledger em ordem cronológica, com paginação por page/size.")
	public LedgerPageResponse ledger(@PathVariable String externalId,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "50") int size) {
		return LedgerPageResponse.from(accountService.ledger(externalId, page, size));
	}
}
