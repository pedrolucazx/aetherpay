package dev.pedrolucazx.aetherpay.payment.service;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import dev.pedrolucazx.aetherpay.accounting.service.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.service.AccountReference;
import dev.pedrolucazx.aetherpay.accounting.service.AccountService;
import dev.pedrolucazx.aetherpay.accounting.service.SystemCode;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentErrorCode;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentException;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentRejectedException;
import dev.pedrolucazx.aetherpay.payment.domain.Transaction;
import dev.pedrolucazx.aetherpay.payment.domain.TransactionStatus;
import dev.pedrolucazx.aetherpay.payment.repository.TransactionMapper;

@Service
public class PaymentService {
	private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

	private final AccountService accountService;
	private final DebitCaptureService debitCaptureService;
	private final TransactionMapper transactionMapper;

	public PaymentService(AccountService accountService, DebitCaptureService debitCaptureService,
			TransactionMapper transactionMapper) {
		this.accountService = accountService;
		this.debitCaptureService = debitCaptureService;
		this.transactionMapper = transactionMapper;
	}

	public Transaction pay(PayCommand command) {
		Optional<AccountReference> buyerOpt = accountService.findReference(command.buyerAccountId());
		Optional<AccountReference> merchantOpt = accountService.findReference(command.merchantAccountId());

		Transaction existing = transactionMapper.findByIdempotencyKey(command.idempotencyKey());
		if (existing != null) {
			return replayOrConflict(existing, command, buyerOpt, merchantOpt);
		}

		AccountReference buyer = buyerOpt.orElseThrow(
				() -> new PaymentException(PaymentErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente."));
		AccountReference merchant = merchantOpt.orElseThrow(
				() -> new PaymentException(PaymentErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente."));

		if (buyer.kind() != AccountKind.CHECKING || merchant.kind() != AccountKind.MERCHANT) {
			throw new PaymentException(PaymentErrorCode.VALIDATION_ERROR,
					"Tipo de conta incompatível com pagamento no débito.");
		}

		long acquirerClearingId = accountService.systemAccountId(SystemCode.ACQUIRER_CLEARING);
		Transaction result;
		try {
			result = debitCaptureService.execute(
					command,
					buyer.accountId(),
					buyer.active(),
					merchant.accountId(),
					merchant.active(),
					acquirerClearingId);
		} catch (DuplicateKeyException ex) {
			Transaction saved = transactionMapper.findByIdempotencyKey(command.idempotencyKey());
			if (saved != null) {
				return replayOrConflict(saved, command, buyerOpt, merchantOpt);
			}
			throw ex;
		}

		return unwrapResult(result);
	}

	private static Transaction replayOrConflict(Transaction existing, PayCommand command,
			Optional<AccountReference> buyerOpt, Optional<AccountReference> merchantOpt) {
		if (buyerOpt.isEmpty() || merchantOpt.isEmpty()) {
			throw new PaymentException(PaymentErrorCode.IDEMPOTENCY_KEY_CONFLICT,
					"Chave de idempotência já usada com conteúdo diferente.");
		}
		AccountReference buyer = buyerOpt.get();
		AccountReference merchant = merchantOpt.get();
		if (!existing.sameContent(buyer.accountId(), merchant.accountId(),
				command.amountCents(), command.paymentMethod(), command.installments())) {
			throw new PaymentException(PaymentErrorCode.IDEMPOTENCY_KEY_CONFLICT,
					"Chave de idempotência já usada com conteúdo diferente.");
		}
		return unwrapResult(existing);
	}

	private static Transaction unwrapResult(Transaction result) {
		if (result.status() == TransactionStatus.REJECTED) {
			PaymentErrorCode code = PaymentErrorCode.valueOf(result.rejectionCode());
			log.info("Pagamento recusado: transactionId={}, status={}, code={}",
					result.transactionUuid(), result.status(), code);
			throw new PaymentRejectedException(code, result.transactionUuid(), result.status());
		}

		log.info("Pagamento processado: transactionId={}, status={}",
				result.transactionUuid(), result.status());
		return result;
	}
}
