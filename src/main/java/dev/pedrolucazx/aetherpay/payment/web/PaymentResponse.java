package dev.pedrolucazx.aetherpay.payment.web;

import java.time.Instant;
import java.time.ZoneOffset;

import dev.pedrolucazx.aetherpay.payment.domain.PaymentMethod;
import dev.pedrolucazx.aetherpay.payment.domain.Transaction;
import dev.pedrolucazx.aetherpay.payment.domain.TransactionStatus;

public record PaymentResponse(
		String transactionId,
		TransactionStatus transactionStatus,
		String buyerAccountId,
		String merchantAccountId,
		PaymentMethod paymentMethod,
		int installments,
		long amountCents,
		long capturedAmountCents,
		Instant capturedAt) {

	public static PaymentResponse from(Transaction transaction, String buyerAccountId, String merchantAccountId) {
		return new PaymentResponse(
				transaction.transactionUuid(),
				transaction.status(),
				buyerAccountId,
				merchantAccountId,
				transaction.paymentMethod(),
				transaction.installments(),
				transaction.amountCents(),
				transaction.capturedAmountCents(),
				transaction.capturedAt().toInstant(ZoneOffset.UTC));
	}
}
