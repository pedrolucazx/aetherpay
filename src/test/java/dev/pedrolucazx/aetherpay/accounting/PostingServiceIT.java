package dev.pedrolucazx.aetherpay.accounting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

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

		// (1) mesmo par de chaves, valor diferente
		String event1 = eventId();
		post(event1, clearing, checking1, 100, OperationType.PIX_RECEIPT);
		long checking1Before = available(checking1);
		long clearingBefore = available(clearing);
		assertThatThrownBy(() -> post(event1, clearing, checking1, 200, OperationType.PIX_RECEIPT))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		assertThat(available(checking1)).isEqualTo(checking1Before);
		assertThat(available(clearing)).isEqualTo(clearingBefore);

		// (2) mesma chave, conta crédito diferente
		long checking2 = newAccount(AccountKind.CHECKING);
		String event2 = eventId();
		post(event2, clearing, checking2, 300, OperationType.PIX_RECEIPT);
		long checking2Before = available(checking2);
		assertThatThrownBy(() -> post(event2, clearing, checking1, 300, OperationType.PIX_RECEIPT))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		assertThat(available(checking2)).isEqualTo(checking2Before);

		// (3) parcial: uma perna existente, outra nova
		long checking3 = newAccount(AccountKind.CHECKING);
		String event3 = eventId();
		post(event3, clearing, checking3, 100, OperationType.PIX_RECEIPT);
		long checking3Before = available(checking3);
		assertThatThrownBy(() -> postingService.post(new PostingCommand(event3, "parcial", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 100, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("x", checking3, EntryType.CREDIT, 100, OperationType.PIX_RECEIPT)))))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		assertThat(available(checking3)).isEqualTo(checking3Before);

		// (4) chaves existentes vindas de posting_ids diferentes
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

		// (5) mesmas chaves, contas, valores, operação e origem, mas description diferente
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

		// Crédito em conta bloqueada é aceito (necessário para estornos) e financia o cenário.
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
}
