package dev.pedrolucazx.aetherpay.payment.domain;

import java.time.LocalDateTime;
import java.util.Objects;

public record Transaction(
		Long id,
		String transactionUuid,
		String idempotencyKey,
		long sourceAccountId,
		long targetAccountId,
		PaymentMethod paymentMethod,
		int installments,
		TransactionStatus status,
		String rejectionCode,
		long amountCents,
		long capturedAmountCents,
		LocalDateTime capturedAt) {

	public static Transaction initiate(String transactionUuid, String idempotencyKey,
			long sourceAccountId, long targetAccountId, PaymentMethod paymentMethod,
			int installments, long amountCents) {
		if (transactionUuid == null || transactionUuid.isBlank()) {
			throw new IllegalStateException("UUID da transação obrigatório.");
		}
		if (idempotencyKey == null || idempotencyKey.isBlank()) {
			throw new IllegalStateException("Chave de idempotência obrigatória.");
		}
		if (paymentMethod == null) {
			throw new IllegalStateException("Meio de pagamento obrigatório.");
		}
		if (installments != 1) {
			throw new IllegalStateException("Parcelamento inválido para débito.");
		}
		if (amountCents <= 0) {
			throw new IllegalStateException("Valor da transação deve ser positivo.");
		}
		return new Transaction(null, transactionUuid, idempotencyKey, sourceAccountId, targetAccountId,
				paymentMethod, installments, TransactionStatus.INITIATED, null, amountCents, 0L, null);
	}

	public Transaction capture(LocalDateTime capturedAt) {
		Objects.requireNonNull(capturedAt, "Data de captura obrigatória.");
		return transitionTo(TransactionStatus.CAPTURED, null, amountCents, capturedAt);
	}

	public boolean sameContent(long sourceAccountId, long targetAccountId, long amountCents,
			PaymentMethod paymentMethod, int installments) {
		return this.sourceAccountId == sourceAccountId
				&& this.targetAccountId == targetAccountId
				&& this.amountCents == amountCents
				&& this.paymentMethod == paymentMethod
				&& this.installments == installments;
	}

	public Transaction decideDebit(boolean buyerActive, boolean merchantActive,
			long availableBalanceCents, LocalDateTime capturedAt) {
		if (!buyerActive || !merchantActive) {
			return reject(PaymentErrorCode.ACCOUNT_NOT_ACTIVE.name());
		}
		if (availableBalanceCents < amountCents) {
			return reject(PaymentErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT.name());
		}
		return capture(capturedAt);
	}

	private Transaction reject(String rejectionCode) {
		if (rejectionCode == null || rejectionCode.isBlank()) {
			throw new IllegalStateException("Código de recusa obrigatório.");
		}
		return transitionTo(TransactionStatus.REJECTED, rejectionCode, 0L, null);
	}

	private Transaction transitionTo(TransactionStatus nextStatus, String nextRejectionCode,
			long nextCapturedAmountCents, LocalDateTime nextCapturedAt) {
		if (!status.canTransitionTo(nextStatus)) {
			throw new IllegalStateException("Transição de estado inválida: " + status + " -> " + nextStatus + ".");
		}
		return new Transaction(id, transactionUuid, idempotencyKey, sourceAccountId, targetAccountId,
				paymentMethod, installments, nextStatus, nextRejectionCode, amountCents,
				nextCapturedAmountCents, nextCapturedAt);
	}
}
