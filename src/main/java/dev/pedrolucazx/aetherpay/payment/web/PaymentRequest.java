package dev.pedrolucazx.aetherpay.payment.web;

import dev.pedrolucazx.aetherpay.payment.domain.PaymentMethod;

public record PaymentRequest(
		String buyerAccountId,
		String merchantAccountId,
		Long amountCents,
		PaymentMethod paymentMethod,
		Integer installments) {
}
