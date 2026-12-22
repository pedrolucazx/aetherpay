package dev.pedrolucazx.aetherpay.payment.web;

import java.net.URI;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import dev.pedrolucazx.aetherpay.payment.domain.PaymentErrorCode;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentException;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentRejectedException;

@RestControllerAdvice(assignableTypes = PaymentController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PaymentExceptionHandler {
	private static final Logger log = LoggerFactory.getLogger(PaymentExceptionHandler.class);

	@ExceptionHandler(PaymentRejectedException.class)
	public ResponseEntity<ProblemDetail> handleRejected(PaymentRejectedException ex) {
		ProblemDetail body = ProblemDetail.forStatusAndDetail(
				HttpStatus.UNPROCESSABLE_CONTENT, detailOf(ex.code()));
		body.setType(URI.create("about:blank"));
		body.setTitle(titleOf(ex.code()));
		body.setProperty("code", ex.code().name());
		body.setProperty("transactionId", ex.transactionId());
		body.setProperty("transactionStatus", ex.transactionStatus().name());
		return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
				.contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.body(body);
	}

	@ExceptionHandler(PaymentException.class)
	public ResponseEntity<ProblemDetail> handlePayment(PaymentException ex) {
		return problem(statusOf(ex.code()), ex.code());
	}

	@ExceptionHandler({
			MissingRequestHeaderException.class,
			HttpMessageNotReadableException.class,
			MethodArgumentTypeMismatchException.class
	})
	public ResponseEntity<ProblemDetail> handleBadRequest(Exception ex) {
		return problem(HttpStatus.BAD_REQUEST, PaymentErrorCode.VALIDATION_ERROR);
	}

	@ExceptionHandler({ DataAccessException.class, TransactionException.class, IllegalStateException.class })
	public ResponseEntity<ProblemDetail> handleTechnical(RuntimeException ex) {
		if (hasCause(ex, DuplicateKeyException.class)) {
			log.error("Falha técnica por chave duplicada: {}", ex.getClass().getName());
		} else {
			log.error("Falha técnica ao processar pagamento", ex);
		}
		if (isTransient(ex)) {
			return problem(HttpStatus.SERVICE_UNAVAILABLE, PaymentErrorCode.SERVICE_UNAVAILABLE);
		}
		return problem(HttpStatus.INTERNAL_SERVER_ERROR, PaymentErrorCode.INTERNAL_ERROR);
	}

	// Conexão perdida: o rollback também falha e TransactionSystemException substitui a causa original.
	private static boolean isTransient(Throwable ex) {
		Throwable current = ex;
		while (current != null) {
			if (current instanceof TransientDataAccessException
					|| current instanceof RecoverableDataAccessException
					|| current instanceof DataAccessResourceFailureException
					|| current instanceof CannotCreateTransactionException
					|| current instanceof TransactionSystemException) {
				return true;
			}
			current = current.getCause();
		}
		return false;
	}

	private static boolean hasCause(Throwable ex, Class<? extends Throwable> type) {
		Throwable current = ex;
		while (current != null) {
			if (type.isInstance(current)) {
				return true;
			}
			current = current.getCause();
		}
		return false;
	}

	private static ResponseEntity<ProblemDetail> problem(HttpStatus status, PaymentErrorCode code) {
		ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detailOf(code));
		body.setType(URI.create("about:blank"));
		body.setTitle(titleOf(code));
		body.setProperty("code", code.name());
		return ResponseEntity.status(status)
				.contentType(MediaType.APPLICATION_PROBLEM_JSON)
				.body(body);
	}

	private static HttpStatus statusOf(PaymentErrorCode code) {
		return switch (code) {
			case VALIDATION_ERROR -> HttpStatus.BAD_REQUEST;
			case ACCOUNT_NOT_FOUND -> HttpStatus.NOT_FOUND;
			case IDEMPOTENCY_KEY_CONFLICT -> HttpStatus.CONFLICT;
			case INSUFFICIENT_FUNDS_OR_LIMIT, ACCOUNT_NOT_ACTIVE -> HttpStatus.UNPROCESSABLE_CONTENT;
			case SERVICE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
			case INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
		};
	}

	private static String titleOf(PaymentErrorCode code) {
		return switch (code) {
			case INSUFFICIENT_FUNDS_OR_LIMIT -> "Saldo ou limite insuficiente";
			case ACCOUNT_NOT_ACTIVE -> "Conta não ativa";
			case VALIDATION_ERROR -> "Requisição inválida";
			case ACCOUNT_NOT_FOUND -> "Conta não encontrada";
			case IDEMPOTENCY_KEY_CONFLICT -> "Conflito de idempotência";
			case SERVICE_UNAVAILABLE -> "Serviço indisponível";
			case INTERNAL_ERROR -> "Erro interno";
		};
	}

	private static String detailOf(PaymentErrorCode code) {
		return switch (code) {
			case INSUFFICIENT_FUNDS_OR_LIMIT -> "Pagamento recusado: saldo insuficiente.";
			case ACCOUNT_NOT_ACTIVE -> "Pagamento recusado: conta não ativa.";
			case VALIDATION_ERROR -> "Dados do pagamento inválidos.";
			case ACCOUNT_NOT_FOUND -> "Conta inexistente.";
			case IDEMPOTENCY_KEY_CONFLICT -> "Chave de idempotência já usada com conteúdo diferente.";
			case SERVICE_UNAVAILABLE -> "Falha temporária. Repita com a mesma chave.";
			case INTERNAL_ERROR -> "Falha inesperada ao processar o pagamento.";
		};
	}
}
