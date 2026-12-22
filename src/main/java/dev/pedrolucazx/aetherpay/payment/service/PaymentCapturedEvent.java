package dev.pedrolucazx.aetherpay.payment.service;

import java.time.Instant;
import java.time.ZoneOffset;

import dev.pedrolucazx.aetherpay.payment.domain.PaymentMethod;
import dev.pedrolucazx.aetherpay.payment.domain.Transaction;

public record PaymentCapturedEvent(
		String eventId,
		String transactionId,
		String buyerAccountId,
		String merchantAccountId,
		PaymentMethod paymentMethod,
		int installments,
		long capturedAmountCents,
		Instant capturedAt) {

	public static PaymentCapturedEvent from(String eventId, Transaction transaction,
			String buyerAccountId, String merchantAccountId) {
		return new PaymentCapturedEvent(
				eventId,
				transaction.transactionUuid(),
				buyerAccountId,
				merchantAccountId,
				transaction.paymentMethod(),
				transaction.installments(),
				transaction.capturedAmountCents(),
				transaction.capturedAt().toInstant(ZoneOffset.UTC));
	}
}
