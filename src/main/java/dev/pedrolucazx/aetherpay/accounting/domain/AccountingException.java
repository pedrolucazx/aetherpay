package dev.pedrolucazx.aetherpay.accounting.domain;

/** Erro de negócio do módulo accounting: código estável, mensagem sem SQL/stack/classe. */
public class AccountingException extends RuntimeException {

	private final ErrorCode code;

	public AccountingException(ErrorCode code, String message) {
		super(message);
		this.code = code;
	}

	public AccountingException(ErrorCode code, String message, Throwable cause) {
		super(message, cause);
		this.code = code;
	}

	public AccountingException(ErrorCode code) {
		this(code, code.name());
	}

	public ErrorCode code() {
		return code;
	}
}
