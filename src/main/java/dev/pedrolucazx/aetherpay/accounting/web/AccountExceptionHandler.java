package dev.pedrolucazx.aetherpay.accounting.web;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;

/**
 * Advice do módulo accounting (ADR 033): Problem Details RFC 9457 com propriedade extra {@code code}.
 * {@code detail} é sempre mensagem de domínio/genérica em português, nunca SQL, stack ou classe.
 * Registrado sem escopo de controller: 405/415 são resolvidos quando nenhum handler foi escolhido
 * ({@code HandlerMethod == null}), e advice restrito por pacote não é consultado nesse caso.
 * Também garante que {@link AccountingException} lançada via porta pública por controller de outro
 * módulo saia como Problem Details + {@code code}.
 */
@RestControllerAdvice
public class AccountExceptionHandler {

	@ExceptionHandler(AccountingException.class)
	public ResponseEntity<ProblemDetail> handleAccounting(AccountingException ex) {
		HttpStatus status = statusOf(ex.code());
		return problem(status, titleOf(ex.code()), ex.getMessage(), ex.code());
	}

	@ExceptionHandler({ HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class })
	public ResponseEntity<ProblemDetail> handleBadRequest(Exception ex) {
		return problem(HttpStatus.BAD_REQUEST, "Requisição inválida",
				"Corpo ou parâmetro da requisição inválido.", ErrorCode.VALIDATION_ERROR);
	}

	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ProblemDetail> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
		return problem(HttpStatus.METHOD_NOT_ALLOWED, "Método não permitido",
				"Método HTTP não suportado para este recurso.", ErrorCode.VALIDATION_ERROR);
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	public ResponseEntity<ProblemDetail> handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex) {
		return problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Tipo de conteúdo não suportado",
				"Content-Type não suportado para este recurso.", ErrorCode.VALIDATION_ERROR);
	}

	private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String title, String detail,
			ErrorCode code) {
		ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
		body.setType(URI.create("about:blank"));
		body.setTitle(title);
		body.setProperty("code", code.name());
		return ResponseEntity.status(status)
				.contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.body(body);
	}

	private static HttpStatus statusOf(ErrorCode code) {
		return switch (code) {
			case VALIDATION_ERROR -> HttpStatus.BAD_REQUEST;
			case ACCOUNT_NOT_FOUND -> HttpStatus.NOT_FOUND;
			case EXTERNAL_ID_CONFLICT, POSTING_KEY_CONFLICT -> HttpStatus.CONFLICT;
			case UNBALANCED_POSTING, INVALID_POSTING, INSUFFICIENT_FUNDS_OR_LIMIT,
					CREDIT_EXCEEDS_USED, ACCOUNT_NOT_ACTIVE, AMOUNT_OVERFLOW -> HttpStatus.UNPROCESSABLE_CONTENT;
		};
	}

	private static String titleOf(ErrorCode code) {
		return switch (code) {
			case VALIDATION_ERROR -> "Requisição inválida";
			case ACCOUNT_NOT_FOUND -> "Conta não encontrada";
			case EXTERNAL_ID_CONFLICT -> "Conflito de identificador externo";
			case POSTING_KEY_CONFLICT -> "Conflito de chave de lançamento";
			case UNBALANCED_POSTING -> "Lançamento desbalanceado";
			case INVALID_POSTING -> "Lançamento inválido";
			case INSUFFICIENT_FUNDS_OR_LIMIT -> "Saldo ou limite insuficiente";
			case CREDIT_EXCEEDS_USED -> "Crédito excede o valor usado";
			case ACCOUNT_NOT_ACTIVE -> "Conta não está ativa";
			case AMOUNT_OVERFLOW -> "Valor fora do limite representável";
		};
	}
}
