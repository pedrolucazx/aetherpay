package dev.pedrolucazx.aetherpay.payment.service;

import java.util.regex.Pattern;

import dev.pedrolucazx.aetherpay.payment.domain.PaymentErrorCode;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentException;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentMethod;

public record PayCommand(
		String idempotencyKey,
		String buyerAccountId,
		String merchantAccountId,
		Long amountCents,
		PaymentMethod paymentMethod,
		Integer installments) {
	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[\\x21-\\x7E]{1,128}");

	public PayCommand {
		if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
			throw invalid("Chave de idempotência obrigatória, com 1 a 128 caracteres ASCII visíveis.");
		}
		if (buyerAccountId == null || buyerAccountId.isBlank()) {
			throw invalid("buyerAccountId obrigatório.");
		}
		if (merchantAccountId == null || merchantAccountId.isBlank()) {
			throw invalid("merchantAccountId obrigatório.");
		}
		if (amountCents == null || amountCents <= 0L) {
			throw invalid("amountCents deve ser maior que zero.");
		}
		if (paymentMethod != PaymentMethod.DEBIT_CARD) {
			throw invalid("paymentMethod deve ser DEBIT_CARD.");
		}
		if (installments != null && installments != 1) {
			throw invalid("installments deve ser 1 no débito.");
		}
		installments = 1;
	}

	private static PaymentException invalid(String message) {
		return new PaymentException(PaymentErrorCode.VALIDATION_ERROR, message);
	}
}
