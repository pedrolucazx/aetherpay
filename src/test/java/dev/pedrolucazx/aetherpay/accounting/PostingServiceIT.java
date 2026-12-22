package dev.pedrolucazx.aetherpay.accounting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountStatus;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.domain.LedgerEntry;
import dev.pedrolucazx.aetherpay.accounting.domain.SystemCode;
import dev.pedrolucazx.aetherpay.accounting.service.EntryType;
import dev.pedrolucazx.aetherpay.accounting.service.OperationType;
import dev.pedrolucazx.aetherpay.accounting.service.PostingCommand;
import dev.pedrolucazx.aetherpay.accounting.service.PostingResult;
import dev.pedrolucazx.aetherpay.accounting.service.PostingService;

class PostingServiceIT extends MySqlIntegrationIT {
	private static final AtomicLong SEQ = new AtomicLong();

	@Autowired PostingService postingService;
	@Autowired DataSource dataSource;
	@Autowired TransactionTemplate transactionTemplate;

	private static String eventId() {
		return "evt-" + SEQ.incrementAndGet() + "-" + UUID.randomUUID().toString().substring(0, 8);
	}

	private static PostingCommand command(String eventId, long debitAccount, long creditAccount, long amount, OperationType operation) {
		return new PostingCommand(eventId, "lançamento de teste", 1L, null, List.of(
				new PostingCommand.Leg("d", debitAccount, EntryType.DEBIT, amount, operation),
				new PostingCommand.Leg("c", creditAccount, EntryType.CREDIT, amount, operation)));
	}

	private PostingResult post(String eventId, long debitAccount, long creditAccount, long amount, OperationType operation) {
		return postingService.post(command(eventId, debitAccount, creditAccount, amount, operation));
	}

	private long fundedChecking(long amount) {
		long checking = newAccount(AccountKind.CHECKING);
		post(eventId(), systemAccountId(SystemCode.PIX_CLEARING), checking, amount, OperationType.PIX_RECEIPT);
		return checking;
	}

	private long available(long accountId) {
		return balanceMapper.findByAccountId(accountId).availableCents();
	}

	private static void assertCode(Throwable ex, ErrorCode code) {
		assertThat(ex).isInstanceOfSatisfying(AccountingException.class,
				e -> assertThat(e.code()).isEqualTo(code));
	}

	@Test
	void transactionIdInexistenteFalhaPelaFkSemAlterarSaldoNemLedger() {
		long checking = fundedChecking(1000);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long clearingBefore = available(clearing);
		PostingCommand orphan = new PostingCommand(eventId(), "transação inexistente", Long.MAX_VALUE, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 500, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c", checking, EntryType.CREDIT, 500, OperationType.PIX_RECEIPT)));

		assertThatThrownBy(() -> postingService.post(orphan)).isInstanceOf(DataIntegrityViolationException.class);

		assertThat(available(checking)).isEqualTo(1000);
		assertThat(available(clearing)).isEqualTo(clearingBefore);
		assertThat(ledgerMapper.findPage(checking, 100, 0)).hasSize(1);
	}

	@Test
	void lancaBalanceadoGravaPernasEAtualizaSaldosComBalanceAfterPorPerna() {
		long checking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long checkingBefore = available(checking);
		long clearingBefore = available(clearing);
		String eventId = eventId();

		PostingResult result = post(eventId, clearing, checking, 1050, OperationType.PIX_RECEIPT);

		assertThat(result.duplicate()).isFalse();
		assertThat(result.postingId()).isNotBlank();
		assertThat(result.legs()).hasSize(2);
		assertThat(available(checking)).isEqualTo(checkingBefore + 1050);
		assertThat(available(clearing)).isEqualTo(clearingBefore - 1050);

		List<LedgerEntry> entries = ledgerMapper.findByPostingId(result.postingId());
		assertThat(entries).hasSize(2);
		assertThat(entries).allSatisfy(e -> {
			assertThat(e.postingId()).isEqualTo(result.postingId());
			assertThat(e.createdAt()).isNotNull();
		});
		assertThat(entries.get(0).entryType().name()).isEqualTo("DEBIT");
		assertThat(entries.get(0).accountId()).isEqualTo(clearing);
		assertThat(entries.get(0).amountCents()).isEqualTo(1050);
		assertThat(entries.get(0).balanceAfterCents()).isEqualTo(clearingBefore - 1050);
		assertThat(entries.get(0).postingKey()).isEqualTo(eventId + ":d");
		assertThat(entries.get(1).entryType().name()).isEqualTo("CREDIT");
		assertThat(entries.get(1).accountId()).isEqualTo(checking);
		assertThat(entries.get(1).balanceAfterCents()).isEqualTo(checkingBefore + 1050);
		assertThat(entries.get(1).postingKey()).isEqualTo(eventId + ":c");
	}

	@Test
	void repetirOMesmoLancamentoEIdempotente() {
		long checking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		PostingCommand command = command(eventId(), clearing, checking, 700, OperationType.PIX_RECEIPT);

		PostingResult first = postingService.post(command);
		long checkingAfter = available(checking);
		long clearingAfter = available(clearing);
		int rows = ledgerMapper.findByPostingId(first.postingId()).size();

		PostingResult second = postingService.post(command);

		assertThat(second.duplicate()).isTrue();
		assertThat(second.postingId()).isEqualTo(first.postingId());
		assertThat(second.legs()).isEqualTo(first.legs());
		assertThat(available(checking)).isEqualTo(checkingAfter);
		assertThat(available(clearing)).isEqualTo(clearingAfter);
		assertThat(ledgerMapper.findByPostingId(first.postingId())).hasSize(rows);
	}

	@Test
	void lancamentosInvalidosNaoGravamNada() {
		long checking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long checkingBefore = available(checking);
		long clearingBefore = available(clearing);
		int rows = ledgerMapper.findPage(checking, 1000, 0).size();

		String unbalanced = eventId();
		assertThatThrownBy(() -> postingService.post(new PostingCommand(unbalanced, "d", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				new PostingCommand.Leg("c", checking, EntryType.CREDIT, 99, OperationType.PURCHASE_CAPTURE)))))
				.satisfies(ex -> assertCode(ex, ErrorCode.UNBALANCED_POSTING));

		String single = eventId();
		assertThatThrownBy(() -> postingService.post(new PostingCommand(single, "d", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE)))))
				.satisfies(ex -> assertCode(ex, ErrorCode.INVALID_POSTING));

		String zero = eventId();
		assertThatThrownBy(() -> postingService.post(new PostingCommand(zero, "d", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 0, OperationType.PURCHASE_CAPTURE),
				new PostingCommand.Leg("c", checking, EntryType.CREDIT, 0, OperationType.PURCHASE_CAPTURE)))))
				.satisfies(ex -> assertCode(ex, ErrorCode.INVALID_POSTING));

		assertThat(available(checking)).isEqualTo(checkingBefore);
		assertThat(available(clearing)).isEqualTo(clearingBefore);
		assertThat(ledgerMapper.findPage(checking, 1000, 0)).hasSize(rows);
	}

	@Test
	void saldoInsuficienteOuLimiteExcedidoAbortaTudo() {
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);

		long emptyChecking = newAccount(AccountKind.CHECKING);
		assertThatThrownBy(() -> post(eventId(), emptyChecking, clearing, 100, OperationType.PURCHASE_CAPTURE))
				.satisfies(ex -> assertCode(ex, ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT));
		assertThat(available(emptyChecking)).isZero();

		long checking = fundedChecking(1000);
		long checkingBefore = available(checking);
		int rows = ledgerMapper.findPage(checking, 1000, 0).size();
		String multi = eventId();
		assertThatThrownBy(() -> postingService.post(new PostingCommand(multi, "multi", 1L, null, List.of(
				new PostingCommand.Leg("d1", checking, EntryType.DEBIT, 600, OperationType.PURCHASE_CAPTURE),
				new PostingCommand.Leg("c1", clearing, EntryType.CREDIT, 600, OperationType.PURCHASE_CAPTURE),
				new PostingCommand.Leg("d2", checking, EntryType.DEBIT, 600, OperationType.PURCHASE_CAPTURE),
				new PostingCommand.Leg("c2", clearing, EntryType.CREDIT, 600, OperationType.PURCHASE_CAPTURE)))))
				.satisfies(ex -> assertCode(ex, ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT));
		assertThat(available(checking)).isEqualTo(checkingBefore);
		assertThat(ledgerMapper.findPage(checking, 1000, 0)).hasSize(rows);

		long card = newAccount(AccountKind.CREDIT_CARD, 1000L, 10, 20);
		int cardRows = ledgerMapper.findPage(card, 1000, 0).size();
		assertThatThrownBy(() -> post(eventId(), card, clearing, 1001, OperationType.PURCHASE_CAPTURE))
				.satisfies(ex -> assertCode(ex, ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT));
		var cardBalance = balanceMapper.findByAccountId(card);
		assertThat(cardBalance.creditUsedCents()).isZero();
		assertThat(ledgerMapper.findPage(card, 1000, 0)).hasSize(cardRows);
	}

	@Test
	void debitoDeSystemAlemDoSaldoEAceito() {
		long checking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long clearingBefore = available(clearing);

		PostingResult result = post(eventId(), clearing, checking, 5000, OperationType.PIX_RECEIPT);

		assertThat(result.duplicate()).isFalse();
		assertThat(available(clearing)).isEqualTo(clearingBefore - 5000);
		assertThat(available(checking)).isEqualTo(5000);
	}

	@Test
	void variasPernasNaMesmaContaMantemSaldoFinalEBalanceAfterCoerentes() {
		long checking = fundedChecking(1000);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long clearingBefore = available(clearing);
		String eventId = eventId();

		PostingResult result = postingService.post(new PostingCommand(eventId, "multi mesma conta", 1L, null, List.of(
				new PostingCommand.Leg("d1", checking, EntryType.DEBIT, 100, OperationType.REFUND),
				new PostingCommand.Leg("c1", checking, EntryType.CREDIT, 40, OperationType.REFUND),
				new PostingCommand.Leg("c2", clearing, EntryType.CREDIT, 60, OperationType.REFUND))));

		assertThat(available(checking)).isEqualTo(940);
		assertThat(result.legs()).extracting(a -> a.balanceAfterCents()).containsExactly(900L, 940L, clearingBefore + 60);
		assertThat(ledgerMapper.findByPostingId(result.postingId()))
				.extracting(LedgerEntry::balanceAfterCents)
				.containsExactly(900L, 940L, clearingBefore + 60);
	}

	@Test
	void mesmaPostingKeyComConteudoDiferenteOuParcialOuPostingIdMistoEConflito() {
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long checking1 = newAccount(AccountKind.CHECKING);

		String event1 = eventId();
		post(event1, clearing, checking1, 100, OperationType.PIX_RECEIPT);
		long checking1Before = available(checking1);
		long clearingBefore = available(clearing);
		assertThatThrownBy(() -> post(event1, clearing, checking1, 200, OperationType.PIX_RECEIPT))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		assertThat(available(checking1)).isEqualTo(checking1Before);
		assertThat(available(clearing)).isEqualTo(clearingBefore);

		long checking2 = newAccount(AccountKind.CHECKING);
		String event2 = eventId();
		post(event2, clearing, checking2, 300, OperationType.PIX_RECEIPT);
		long checking2Before = available(checking2);
		assertThatThrownBy(() -> post(event2, clearing, checking1, 300, OperationType.PIX_RECEIPT))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		assertThat(available(checking2)).isEqualTo(checking2Before);

		long checking3 = newAccount(AccountKind.CHECKING);
		String event3 = eventId();
		post(event3, clearing, checking3, 100, OperationType.PIX_RECEIPT);
		long checking3Before = available(checking3);
		assertThatThrownBy(() -> postingService.post(new PostingCommand(event3, "parcial", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 100, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("x", checking3, EntryType.CREDIT, 100, OperationType.PIX_RECEIPT)))))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		assertThat(available(checking3)).isEqualTo(checking3Before);

		long checking4 = newAccount(AccountKind.CHECKING);
		String event4 = eventId();
		postingService.post(new PostingCommand(event4, "p1", 1L, null, List.of(
				new PostingCommand.Leg("a", clearing, EntryType.DEBIT, 50, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("b", checking4, EntryType.CREDIT, 50, OperationType.PIX_RECEIPT))));
		postingService.post(new PostingCommand(event4, "p2", 1L, null, List.of(
				new PostingCommand.Leg("x", clearing, EntryType.DEBIT, 50, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("y", checking4, EntryType.CREDIT, 50, OperationType.PIX_RECEIPT))));
		long checking4Before = available(checking4);
		assertThatThrownBy(() -> postingService.post(new PostingCommand(event4, "misto", 1L, null, List.of(
				new PostingCommand.Leg("a", clearing, EntryType.DEBIT, 50, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("y", checking4, EntryType.CREDIT, 50, OperationType.PIX_RECEIPT)))))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		assertThat(available(checking4)).isEqualTo(checking4Before);

		long checking5 = newAccount(AccountKind.CHECKING);
		String event5 = eventId();
		postingService.post(new PostingCommand(event5, "descrição original", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 80, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c", checking5, EntryType.CREDIT, 80, OperationType.PIX_RECEIPT))));
		long checking5Before = available(checking5);
		long clearing5Before = available(clearing);
		assertThatThrownBy(() -> postingService.post(new PostingCommand(event5, "outra descrição", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 80, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c", checking5, EntryType.CREDIT, 80, OperationType.PIX_RECEIPT)))))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		assertThat(available(checking5)).isEqualTo(checking5Before);
		assertThat(available(clearing)).isEqualTo(clearing5Before);
	}

	@Test
	void contaInexistenteRetornaAccountNotFound() {
		long checking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long missing = 9_000_000_000L;
		long checkingBefore = available(checking);
		long clearingBefore = available(clearing);

		assertThatThrownBy(() -> post(eventId(), clearing, missing, 100, OperationType.PURCHASE_CAPTURE))
				.satisfies(ex -> assertCode(ex, ErrorCode.ACCOUNT_NOT_FOUND));
		assertThatThrownBy(() -> post(eventId(), missing, missing + 1, 100, OperationType.PURCHASE_CAPTURE))
				.satisfies(ex -> assertCode(ex, ErrorCode.ACCOUNT_NOT_FOUND));
		assertThat(available(checking)).isEqualTo(checkingBefore);
		assertThat(available(clearing)).isEqualTo(clearingBefore);
	}

	@Test
	void invarianteDebitoIgualCreditoESaldoIgualSomaDasPernas() throws Exception {
		long checking = fundedChecking(2000);
		long merchant = newAccount(AccountKind.MERCHANT);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		post(eventId(), clearing, merchant, 750, OperationType.PIX_RECEIPT);
		post(eventId(), checking, clearing, 100, OperationType.PIX_RETURN);
		post(eventId(), merchant, clearing, 50, OperationType.CHARGEBACK_FEE);

		try (Connection connection = dataSource.getConnection()) {
			try (Statement st = connection.createStatement();
					ResultSet rs = st.executeQuery(
							"SELECT posting_id FROM ledger_entries GROUP BY posting_id HAVING "
									+ "SUM(CASE WHEN entry_type = 'DEBIT' THEN amount_cents ELSE 0 END) <> "
									+ "SUM(CASE WHEN entry_type = 'CREDIT' THEN amount_cents ELSE 0 END)")) {
				List<String> unbalanced = new ArrayList<>();
				while (rs.next()) {
					unbalanced.add(rs.getString(1));
				}
				assertThat(unbalanced).isEmpty();
			}
			try (Statement st = connection.createStatement();
					ResultSet rs = st.executeQuery(
							"SELECT a.external_id, a.kind, b.available_balance, b.credit_used, "
									+ "COALESCE(SUM(CASE WHEN l.entry_type = 'DEBIT' THEN l.amount_cents ELSE 0 END), 0) AS debits, "
									+ "COALESCE(SUM(CASE WHEN l.entry_type = 'CREDIT' THEN l.amount_cents ELSE 0 END), 0) AS credits "
									+ "FROM accounts a JOIN balance_records b ON b.account_id = a.id "
									+ "LEFT JOIN ledger_entries l ON l.account_id = a.id "
									+ "GROUP BY a.id, a.external_id, a.kind, b.available_balance, b.credit_used")) {
				int checked = 0;
				while (rs.next()) {
					checked++;
					String externalId = rs.getString("external_id");
					String kind = rs.getString("kind");
					long available = rs.getLong("available_balance");
					long used = rs.getLong("credit_used");
					long debits = rs.getLong("debits");
					long credits = rs.getLong("credits");
					if ("CREDIT_CARD".equals(kind)) {
						assertThat(used).as("cartão %s", externalId).isEqualTo(debits - credits);
					} else {
						assertThat(available).as("conta %s (%s)", externalId, kind).isEqualTo(credits - debits);
					}
				}
				assertThat(checked).isGreaterThan(5);
			}
		}
	}

	@Test
	void contaBloqueadaRecusaDebitEmCheckingMasAceitaCreditEMerchantAceitaClawback() {
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long blockedChecking = newAccountWithStatus(AccountKind.CHECKING, AccountStatus.BLOCKED);

		post(eventId(), clearing, blockedChecking, 1000, OperationType.PIX_RECEIPT);
		assertThat(available(blockedChecking)).isEqualTo(1000);

		long clearingBefore = available(clearing);
		int rows = ledgerMapper.findPage(blockedChecking, 1000, 0).size();
		assertThatThrownBy(() -> post(eventId(), blockedChecking, clearing, 100, OperationType.REFUND))
				.satisfies(ex -> assertCode(ex, ErrorCode.ACCOUNT_NOT_ACTIVE));
		assertThat(available(blockedChecking)).isEqualTo(1000);
		assertThat(available(clearing)).isEqualTo(clearingBefore);
		assertThat(ledgerMapper.findPage(blockedChecking, 1000, 0)).hasSize(rows);

		long blockedMerchant = newAccountWithStatus(AccountKind.MERCHANT, AccountStatus.BLOCKED);
		PostingResult clawback = post(eventId(), blockedMerchant, clearing, 100, OperationType.CHARGEBACK_CLAWBACK);
		assertThat(clawback.duplicate()).isFalse();
		assertThat(available(blockedMerchant)).isEqualTo(-100);
	}

	@Test
	void merchantPodeFicarNegativoPorChargebackFee() {
		long merchant = newAccount(AccountKind.MERCHANT);
		long feeRevenue = systemAccountId(SystemCode.FEE_REVENUE);
		long feeBefore = available(feeRevenue);

		post(eventId(), merchant, feeRevenue, 1500, OperationType.CHARGEBACK_FEE);

		assertThat(available(merchant)).isEqualTo(-1500);
		assertThat(available(feeRevenue)).isEqualTo(feeBefore + 1500);
	}

	@Test
	void replayContinuaIdempotenteAposSaldoInsuficienteOuContaBloqueada() throws Exception {
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);

		long checking = fundedChecking(1000);
		String debitEvent = eventId();
		PostingCommand debit = command(debitEvent, checking, clearing, 1000, OperationType.PURCHASE_CAPTURE);
		PostingResult original = postingService.post(debit);
		assertThat(available(checking)).isZero();
		long clearingAfter = available(clearing);

		PostingResult afterBalanceChange = postingService.post(debit);
		assertThat(afterBalanceChange.duplicate()).isTrue();
		assertThat(afterBalanceChange.postingId()).isEqualTo(original.postingId());
		assertThat(afterBalanceChange.legs()).isEqualTo(original.legs());
		assertThat(available(checking)).isZero();
		assertThat(available(clearing)).isEqualTo(clearingAfter);
		assertThat(ledgerMapper.findByPostingId(original.postingId())).hasSize(2);

		long blocked = newAccount(AccountKind.CHECKING);
		post(eventId(), clearing, blocked, 500, OperationType.PIX_RECEIPT);
		String blockedEvent = eventId();
		PostingCommand blockedDebit = command(blockedEvent, blocked, clearing, 200, OperationType.PURCHASE_CAPTURE);
		PostingResult blockedOriginal = postingService.post(blockedDebit);
		long blockedBefore = available(blocked);
		long clearingBeforeBlockedReplay = available(clearing);
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"UPDATE accounts SET status = 'BLOCKED' WHERE id = ?")) {
			ps.setLong(1, blocked);
			assertThat(ps.executeUpdate()).isEqualTo(1);
		}

		PostingResult afterBlocked = postingService.post(blockedDebit);
		assertThat(afterBlocked.duplicate()).isTrue();
		assertThat(afterBlocked.postingId()).isEqualTo(blockedOriginal.postingId());
		assertThat(available(blocked)).isEqualTo(blockedBefore);
		assertThat(available(clearing)).isEqualTo(clearingBeforeBlockedReplay);
		assertThat(ledgerMapper.findByPostingId(blockedOriginal.postingId())).hasSize(2);
	}

	@Test
	void subconjuntoDePernasDeLancamentoOriginalDeQuatroPernasEConflito() {
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long checking = newAccount(AccountKind.CHECKING);
		String event = eventId();
		PostingResult original = postingService.post(new PostingCommand(event, "quatro pernas", 1L, null, List.of(
				new PostingCommand.Leg("d1", clearing, EntryType.DEBIT, 50, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("d2", clearing, EntryType.DEBIT, 30, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c1", checking, EntryType.CREDIT, 50, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c2", checking, EntryType.CREDIT, 30, OperationType.PIX_RECEIPT))));
		assertThat(ledgerMapper.findByPostingId(original.postingId())).hasSize(4);
		long checkingBefore = available(checking);
		long clearingBefore = available(clearing);

		assertThatThrownBy(() -> postingService.post(new PostingCommand(event, "quatro pernas", 1L, null, List.of(
				new PostingCommand.Leg("d1", clearing, EntryType.DEBIT, 50, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c1", checking, EntryType.CREDIT, 50, OperationType.PIX_RECEIPT)))))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		assertThat(available(checking)).isEqualTo(checkingBefore);
		assertThat(available(clearing)).isEqualTo(clearingBefore);
		assertThat(ledgerMapper.findByPostingId(original.postingId())).hasSize(4);
	}

	@Test
	void replayDentroDeSnapshotRepeatableReadAntigoVeCommitConcorrente() throws Exception {
		long checking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long clearingBefore = available(clearing);
		PostingCommand command = command(eventId(), clearing, checking, 100, OperationType.PIX_RECEIPT);
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			transactionTemplate.executeWithoutResult(status -> {
				assertThat(ledgerMapper.findPage(checking, 10, 0)).isEmpty();
				try {
					Future<PostingResult> winner = pool.submit(() -> postingService.post(command));
					PostingResult created = winner.get(30, TimeUnit.SECONDS);
					assertThat(created.duplicate()).isFalse();
					PostingResult replay = postingService.post(command);
					assertThat(replay.duplicate()).isTrue();
					assertThat(replay.postingId()).isEqualTo(created.postingId());
					assertThat(replay.legs()).isEqualTo(created.legs());
				} catch (Exception ex) {
					throw new IllegalStateException(ex);
				}
			});
		} finally {
			pool.shutdownNow();
		}
		assertThat(ledgerMapper.findPage(checking, 10, 0)).hasSize(1);
		assertThat(available(checking)).isEqualTo(100);
		assertThat(available(clearing)).isEqualTo(clearingBefore - 100);
	}

	@Test
	void lockWaitTimeoutNaoEVistoComoDuplicata() throws Exception {
		long checking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long clearingBefore = available(clearing);
		String event = eventId();
		try (Connection holder = dataSource.getConnection()) {
			holder.setAutoCommit(false);
			try (PreparedStatement ps = holder.prepareStatement(
					"SELECT account_id FROM balance_records WHERE account_id = ? FOR UPDATE")) {
				ps.setLong(1, checking);
				try (ResultSet rs = ps.executeQuery()) {
					assertThat(rs.next()).isTrue();
				}
			}
			assertThatThrownBy(() -> post(event, clearing, checking, 100, OperationType.PIX_RECEIPT))
					.satisfies(ex -> {
						Throwable root = ex;
						while (root.getCause() != null) {
							root = root.getCause();
						}
						assertThat(root).isNotInstanceOf(AccountingException.class);
						assertThat(root.getMessage()).contains("Lock wait timeout exceeded");
					});
			holder.rollback();
		}
		assertThat(available(checking)).isZero();
		assertThat(available(clearing)).isEqualTo(clearingBefore);
		assertThat(ledgerMapper.findPage(checking, 10, 0)).isEmpty();
	}

	@Test
	void postNuloRetornaInvalidPosting() {
		assertThatThrownBy(() -> postingService.post(null))
				.satisfies(ex -> assertCode(ex, ErrorCode.INVALID_POSTING));
	}

	@Test
	void erroDeNegocioMarcaTransacaoDoChamadorComoRollbackOnly() {
		long emptyChecking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);

		assertThatThrownBy(() -> transactionTemplate.execute(status -> {
			try {
				post(eventId(), emptyChecking, clearing, 100, OperationType.PURCHASE_CAPTURE);
			} catch (AccountingException ex) {
				assertCode(ex, ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT);
			}
			return null;
		})).isInstanceOf(org.springframework.transaction.UnexpectedRollbackException.class);
	}

	@Test
	void lockBalancesForaDeTransacaoLancaIllegalTransactionStateException() {
		long checking = newAccount(AccountKind.CHECKING);

		assertThatThrownBy(() -> postingService.lockBalances(List.of(checking)))
				.isInstanceOf(IllegalTransactionStateException.class);
	}
}
