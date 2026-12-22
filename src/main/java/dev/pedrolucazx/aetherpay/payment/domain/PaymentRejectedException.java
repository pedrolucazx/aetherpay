package dev.pedrolucazx.aetherpay.payment.domain;

public class PaymentRejectedException extends PaymentException {
	private final String transactionId;
	private final TransactionStatus transactionStatus;

	public PaymentRejectedException(PaymentErrorCode code, String transactionId, TransactionStatus transactionStatus) {
		super(code, "Pagamento recusado.");
		this.transactionId = transactionId;
		this.transactionStatus = transactionStatus;
	}

	public String transactionId() {
		return transactionId;
	}

	public TransactionStatus transactionStatus() {
		return transactionStatus;
	}
}
