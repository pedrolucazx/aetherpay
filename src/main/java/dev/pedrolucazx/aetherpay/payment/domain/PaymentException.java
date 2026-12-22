package dev.pedrolucazx.aetherpay.payment.domain;

public class PaymentException extends RuntimeException {
	private final PaymentErrorCode code;

	public PaymentException(PaymentErrorCode code, String message) {
		super(message);
		this.code = code;
	}

	public PaymentException(PaymentErrorCode code, String message, Throwable cause) {
		super(message, cause);
		this.code = code;
	}

	public PaymentErrorCode code() {
		return code;
	}
}
