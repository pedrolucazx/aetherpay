package dev.pedrolucazx.aetherpay.payment.service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.pedrolucazx.aetherpay.accounting.service.BalanceView;
import dev.pedrolucazx.aetherpay.accounting.service.EntryType;
import dev.pedrolucazx.aetherpay.accounting.service.OperationType;
import dev.pedrolucazx.aetherpay.accounting.service.PostingCommand;
import dev.pedrolucazx.aetherpay.accounting.service.PostingService;
import dev.pedrolucazx.aetherpay.infrastructure.service.OutboxService;
import dev.pedrolucazx.aetherpay.payment.domain.Transaction;
import dev.pedrolucazx.aetherpay.payment.domain.TransactionStatus;
import dev.pedrolucazx.aetherpay.payment.repository.TransactionMapper;

@Service
public class DebitCaptureService {
	private final PostingService postingService;
	private final TransactionMapper transactionMapper;
	private final OutboxService outboxService;

	public DebitCaptureService(PostingService postingService, TransactionMapper transactionMapper,
			OutboxService outboxService) {
		this.postingService = postingService;
		this.transactionMapper = transactionMapper;
		this.outboxService = outboxService;
	}

	@Transactional
	public Transaction execute(PayCommand command, long buyerAccountId, boolean buyerActive,
			long merchantAccountId, boolean merchantActive, long acquirerClearingAccountId) {
		List<BalanceView> locked = postingService.lockBalances(List.of(buyerAccountId, acquirerClearingAccountId));
		BalanceView buyerBalance = locked.stream()
				.filter(balance -> balance.accountId() == buyerAccountId)
				.findFirst()
				.orElseThrow(() -> new IllegalStateException("Registro de saldo ausente para conta " + buyerAccountId));

		LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
		Transaction decided = Transaction.initiate(
				UUID.randomUUID().toString(),
				command.idempotencyKey(),
				buyerAccountId,
				merchantAccountId,
				command.paymentMethod(),
				command.installments(),
				command.amountCents())
				.decideDebit(buyerActive, merchantActive, buyerBalance.availableBalanceCents(), now);

		int inserted = transactionMapper.insert(decided);
		if (inserted != 1) {
			throw new IllegalStateException("Inserção de transação afetou " + inserted + " linhas.");
		}
		Transaction saved = transactionMapper.findByIdempotencyKey(command.idempotencyKey());
		if (saved == null) {
			throw new IllegalStateException("Transação não encontrada após inserção.");
		}

		if (saved.status() == TransactionStatus.CAPTURED) {
			String eventId = "capture-" + saved.transactionUuid();
			postingService.post(new PostingCommand(
					eventId,
					"Captura débito",
					saved.id(),
					null,
					List.of(
							new PostingCommand.Leg("debit", buyerAccountId, EntryType.DEBIT,
									saved.capturedAmountCents(), OperationType.PURCHASE_CAPTURE),
							new PostingCommand.Leg("credit", acquirerClearingAccountId, EntryType.CREDIT,
									saved.capturedAmountCents(), OperationType.PURCHASE_CAPTURE))));

			outboxService.append(
					eventId,
					"TRANSACTION",
					saved.transactionUuid(),
					"PaymentCapturedEvent",
					PaymentCapturedEvent.from(eventId, saved, command.buyerAccountId(), command.merchantAccountId()));
		}

		return saved;
	}
}
