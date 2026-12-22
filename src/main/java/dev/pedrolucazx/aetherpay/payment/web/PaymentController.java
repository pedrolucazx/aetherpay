package dev.pedrolucazx.aetherpay.payment.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import dev.pedrolucazx.aetherpay.payment.domain.Transaction;
import dev.pedrolucazx.aetherpay.payment.service.PayCommand;
import dev.pedrolucazx.aetherpay.payment.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/payments")
@Tag(name = "Pagamentos", description = "Processamento de pagamentos")
public class PaymentController {
	private final PaymentService paymentService;

	public PaymentController(PaymentService paymentService) {
		this.paymentService = paymentService;
	}

	// produces recusa Accept incompatível antes de pay(), e não depois de capturar
	@PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
	@Operation(summary = "Processa um pagamento no débito",
			description = "Executa pagamento no débito com captura imediata e idempotência por Idempotency-Key.")
	public ResponseEntity<PaymentResponse> pay(
			@RequestHeader("Idempotency-Key") String idempotencyKey,
			@RequestBody PaymentRequest request) {
		PayCommand command = new PayCommand(
				idempotencyKey,
				request.buyerAccountId(),
				request.merchantAccountId(),
				request.amountCents(),
				request.paymentMethod(),
				request.installments());
		Transaction transaction = paymentService.pay(command);
		return ResponseEntity.status(HttpStatus.CREATED)
				.body(PaymentResponse.from(transaction, command.buyerAccountId(), command.merchantAccountId()));
	}
}
