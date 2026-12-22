package dev.pedrolucazx.aetherpay.payment.service;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

@Service
public class PaymentService {
	private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

	private final AccountService accountService;
	private final DebitCaptureService debitCaptureService;

	public PaymentService(AccountService accountService, DebitCaptureService debitCaptureService) {
		this.accountService = accountService;
		this.debitCaptureService = debitCaptureService;
	}

	public Transaction pay(PayCommand command) {
		Optional<AccountReference> buyerOpt = accountService.findReference(command.buyerAccountId());
		Optional<AccountReference> merchantOpt = accountService.findReference(command.merchantAccountId());

		AccountReference buyer = buyerOpt.orElseThrow(
				() -> new PaymentException(PaymentErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente."));
		AccountReference merchant = merchantOpt.orElseThrow(
				() -> new PaymentException(PaymentErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente."));

		if (buyer.kind() != AccountKind.CHECKING || merchant.kind() != AccountKind.MERCHANT) {
			throw new PaymentException(PaymentErrorCode.VALIDATION_ERROR,
					"Tipo de conta incompatível com pagamento no débito.");
		}

		long acquirerClearingId = accountService.systemAccountId(SystemCode.ACQUIRER_CLEARING);
		Transaction result = debitCaptureService.execute(
				command,
				buyer.accountId(),
				buyer.active(),
				merchant.accountId(),
				merchant.active(),
				acquirerClearingId);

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
