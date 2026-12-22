package dev.pedrolucazx.aetherpay.accounting.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountStatus;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.Balance;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.domain.LedgerEntry;
import dev.pedrolucazx.aetherpay.accounting.repository.AccountMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.AccountRef;
import dev.pedrolucazx.aetherpay.accounting.repository.BalanceMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.LedgerMapper;

class PostingServiceTest {
	private static final long DEBIT_ACCOUNT = 1L;
	private static final long CREDIT_ACCOUNT = 2L;
	private static final String EVENT = "evt-1";
	private static final String DESCRIPTION = "lançamento de teste";

	private final AccountMapper accountMapper = mock(AccountMapper.class);
	private final BalanceMapper balanceMapper = mock(BalanceMapper.class);
	private final LedgerMapper ledgerMapper = mock(LedgerMapper.class);
	private final PostingService service = new PostingService(accountMapper, balanceMapper, ledgerMapper);

	private static PostingCommand command() {
		return new PostingCommand(EVENT, DESCRIPTION, 1L, null, List.of(
				new PostingCommand.Leg("d", DEBIT_ACCOUNT, EntryType.DEBIT, 100L, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c", CREDIT_ACCOUNT, EntryType.CREDIT, 100L, OperationType.PIX_RECEIPT)));
	}

	private static AccountRef ref(long id, dev.pedrolucazx.aetherpay.accounting.domain.AccountKind kind) {
		return new AccountRef(id, kind, AccountStatus.ACTIVE);
	}

	private static Balance balance(long accountId, long available) {
		return new Balance(accountId, available, 0L, 0L, 0L, 0L);
	}

	private void stubSystemDebit() {
		when(accountMapper.findKindAndStatusByIds(anyList())).thenReturn(List.of(
				ref(DEBIT_ACCOUNT, dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.SYSTEM),
				ref(CREDIT_ACCOUNT, dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.CHECKING)));
		when(balanceMapper.lockBalancesForUpdate(anyList())).thenReturn(List.of(
				balance(DEBIT_ACCOUNT, 0L), balance(CREDIT_ACCOUNT, 0L)));
	}

	private void stubCheckingDebitSemSaldo() {
		when(accountMapper.findKindAndStatusByIds(anyList())).thenReturn(List.of(
				ref(DEBIT_ACCOUNT, dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.CHECKING),
				ref(CREDIT_ACCOUNT, dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.SYSTEM)));
		when(balanceMapper.lockBalancesForUpdate(anyList())).thenReturn(List.of(
				balance(DEBIT_ACCOUNT, 0L), balance(CREDIT_ACCOUNT, 0L)));
	}

	private static List<LedgerEntry> entries(String eventId, String postingId, long amount, String description) {
		LocalDateTime createdAt = LocalDateTime.of(2026, 12, 19, 12, 0, 0);
		return List.of(
				new LedgerEntry(1L, "uuid-d", postingId, eventId + ":d", 1L, null, DEBIT_ACCOUNT,
						dev.pedrolucazx.aetherpay.accounting.domain.EntryType.DEBIT,
						dev.pedrolucazx.aetherpay.accounting.domain.OperationType.PIX_RECEIPT,
						amount, 900L, description, 2, createdAt),
				new LedgerEntry(2L, "uuid-c", postingId, eventId + ":c", 1L, null, CREDIT_ACCOUNT,
						dev.pedrolucazx.aetherpay.accounting.domain.EntryType.CREDIT,
						dev.pedrolucazx.aetherpay.accounting.domain.OperationType.PIX_RECEIPT,
						amount, 100L, description, 2, createdAt));
	}

	private static DuplicateKeyException postingKeyDuplicate() {
		return new DuplicateKeyException("Duplicate entry 'evt-1:d' for key 'ledger_entries.posting_key'");
	}

	private static void assertCode(Throwable ex, ErrorCode code) {
		assertThat(ex).isInstanceOfSatisfying(AccountingException.class,
				e -> assertThat(e.code()).isEqualTo(code));
	}

	@Test
	void postNuloRetornaInvalidPostingSemTocarMappers() {
		assertThatThrownBy(() -> service.post(null))
				.satisfies(ex -> assertCode(ex, ErrorCode.INVALID_POSTING));
		verifyNoInteractions(accountMapper, balanceMapper, ledgerMapper);
	}

	@Test
	void pernaNulaNoComandoRetornaInvalidPostingSemNullPointer() {
		PostingCommand command = new PostingCommand(EVENT, DESCRIPTION, 1L, null, Arrays.asList(
				new PostingCommand.Leg("d", DEBIT_ACCOUNT, EntryType.DEBIT, 100L, OperationType.PIX_RECEIPT),
				null));

		assertThatThrownBy(() -> service.post(command))
				.satisfies(ex -> assertCode(ex, ErrorCode.INVALID_POSTING));
		verifyNoInteractions(accountMapper, balanceMapper, ledgerMapper);
	}

	@Test
	void contaInexistenteRetornaAccountNotFoundSemTravarSaldo() {
		when(accountMapper.findKindAndStatusByIds(anyList())).thenReturn(List.of(
				ref(DEBIT_ACCOUNT, dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.SYSTEM)));

		assertThatThrownBy(() -> service.post(command()))
				.satisfies(ex -> assertCode(ex, ErrorCode.ACCOUNT_NOT_FOUND));
		verify(balanceMapper, never()).lockBalancesForUpdate(anyList());
		verifyNoInteractions(ledgerMapper);
	}

	@Test
	void saldoAusenteAposContasValidasViraErroInterno() {
		when(accountMapper.findKindAndStatusByIds(anyList())).thenReturn(List.of(
				ref(DEBIT_ACCOUNT, dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.SYSTEM),
				ref(CREDIT_ACCOUNT, dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.CHECKING)));
		when(balanceMapper.lockBalancesForUpdate(anyList())).thenReturn(List.of(balance(DEBIT_ACCOUNT, 0L)));

		assertThatThrownBy(() -> service.post(command()))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Registro de saldo ausente");
		verifyNoInteractions(ledgerMapper);
	}

	@Test
	void insertDeLedgerComZeroLinhasViraErroInterno() {
		stubSystemDebit();
		when(ledgerMapper.insertEntries(anyList())).thenReturn(0);

		assertThatThrownBy(() -> service.post(command()))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Inserção do ledger afetou 0 linhas");
		verify(balanceMapper, never()).update(any());
	}

	@Test
	void updateDeSaldoComZeroLinhasViraErroInterno() {
		stubSystemDebit();
		when(ledgerMapper.insertEntries(anyList())).thenReturn(2);
		when(balanceMapper.update(any())).thenReturn(0);

		assertThatThrownBy(() -> service.post(command()))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Atualização de saldo concorrente");
	}

	@Test
	void erroDeAplicacaoSemChavesExistentesERelancadoOriginal() {
		stubCheckingDebitSemSaldo();
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(List.of());

		assertThatThrownBy(() -> service.post(command()))
				.isInstanceOfSatisfying(AccountingException.class,
						ex -> assertThat(ex.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT));
		verify(ledgerMapper).lockEntriesByPostingKeys(List.of(EVENT + ":d", EVENT + ":c"));
		verify(ledgerMapper, never()).insertEntries(anyList());
		verify(balanceMapper, never()).update(any());
	}

	@Test
	void erroDeAplicacaoComLancamentoOriginalDevolveDuplicata() {
		stubCheckingDebitSemSaldo();
		List<LedgerEntry> original = entries(EVENT, "post-orig", 100L, DESCRIPTION);
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(original);

		PostingResult replay = service.post(command());

		assertThat(replay.duplicate()).isTrue();
		assertThat(replay.postingId()).isEqualTo("post-orig");
		assertThat(replay.legs()).hasSize(2);
		assertThat(replay.legs()).extracting(AppliedLeg::balanceAfterCents).containsExactly(900L, 100L);
		verify(ledgerMapper, never()).insertEntries(anyList());
		verify(balanceMapper, never()).update(any());
	}

	@Test
	void duplicateKeyInesperadaERelancadaSemResolver() {
		stubSystemDebit();
		DuplicateKeyException unexpected = new DuplicateKeyException(
				"Duplicate entry 'uuid-d' for key 'ledger_entries.entry_uuid'");
		when(ledgerMapper.insertEntries(anyList())).thenThrow(unexpected);

		assertThatThrownBy(() -> service.post(command()))
				.isSameAs(unexpected);
		verify(ledgerMapper, never()).lockEntriesByPostingKeys(anyList());
		verify(balanceMapper, never()).update(any());
	}

	@Test
	void duplicataDePostingKeyResolveReplayCompleto() {
		stubSystemDebit();
		List<LedgerEntry> original = entries(EVENT, "post-orig", 100L, DESCRIPTION);
		when(ledgerMapper.insertEntries(anyList())).thenThrow(postingKeyDuplicate());
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(original);

		PostingResult replay = service.post(command());

		assertThat(replay.duplicate()).isTrue();
		assertThat(replay.postingId()).isEqualTo("post-orig");
		assertThat(replay.legs()).extracting(AppliedLeg::amountCents).containsExactly(100L, 100L);
		assertThat(replay.legs()).extracting(AppliedLeg::balanceAfterCents).containsExactly(900L, 100L);
		verify(balanceMapper, never()).update(any());
	}

	@Test
	void duplicataDePostingKeySemRegistroViraErroInternoComCausa() {
		stubSystemDebit();
		DuplicateKeyException duplicate = postingKeyDuplicate();
		when(ledgerMapper.insertEntries(anyList())).thenThrow(duplicate);
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(List.of());

		assertThatThrownBy(() -> service.post(command()))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Duplicata de posting_key sem registro correspondente")
				.hasCause(duplicate);
	}

	@Test
	void duplicataComChavesParciaisEConflitoComCausa() {
		stubSystemDebit();
		DuplicateKeyException duplicate = postingKeyDuplicate();
		List<LedgerEntry> original = entries(EVENT, "post-orig", 100L, DESCRIPTION);
		when(ledgerMapper.insertEntries(anyList())).thenThrow(duplicate);
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(List.of(original.get(0)));

		assertThatThrownBy(() -> service.post(command()))
				.isInstanceOfSatisfying(AccountingException.class, ex -> {
					assertThat(ex.code()).isEqualTo(ErrorCode.POSTING_KEY_CONFLICT);
					assertThat(ex.getCause()).isSameAs(duplicate);
				});
	}

	@Test
	void duplicataComConteudoDivergenteEConflitoComCausa() {
		stubSystemDebit();
		DuplicateKeyException duplicate = postingKeyDuplicate();
		List<LedgerEntry> original = entries(EVENT, "post-orig", 100L, "outra descrição");
		when(ledgerMapper.insertEntries(anyList())).thenThrow(duplicate);
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(original);

		assertThatThrownBy(() -> service.post(command()))
				.isInstanceOfSatisfying(AccountingException.class, ex -> {
					assertThat(ex.code()).isEqualTo(ErrorCode.POSTING_KEY_CONFLICT);
					assertThat(ex.getCause()).isSameAs(duplicate);
				});
	}

	@Test
	void duplicataComLancamentoOriginalDeOutroTamanhoEConflitoComCausa() {
		stubSystemDebit();
		DuplicateKeyException duplicate = postingKeyDuplicate();
		List<LedgerEntry> original = entries(EVENT, "post-orig", 100L, DESCRIPTION).stream()
				.map(e -> new LedgerEntry(e.id(), e.entryUuid(), e.postingId(), e.postingKey(), e.transactionId(),
						e.pixReceiptId(), e.accountId(), e.entryType(), e.operationType(), e.amountCents(),
						e.balanceAfterCents(), e.description(), 3, e.createdAt()))
				.toList();
		when(ledgerMapper.insertEntries(anyList())).thenThrow(duplicate);
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(original);

		assertThatThrownBy(() -> service.post(command()))
				.isInstanceOfSatisfying(AccountingException.class, ex -> {
					assertThat(ex.code()).isEqualTo(ErrorCode.POSTING_KEY_CONFLICT);
					assertThat(ex.getCause()).isSameAs(duplicate);
				});
	}

	@Test
	void duplicataComPostingIdsMistosEConflitoComCausa() {
		stubSystemDebit();
		DuplicateKeyException duplicate = postingKeyDuplicate();
		List<LedgerEntry> original = entries(EVENT, "post-orig", 100L, DESCRIPTION);
		List<LedgerEntry> mixed = List.of(original.get(0), new LedgerEntry(
				original.get(1).id(), original.get(1).entryUuid(), "post-outro",
				original.get(1).postingKey(), original.get(1).transactionId(),
				original.get(1).pixReceiptId(), original.get(1).accountId(),
				original.get(1).entryType(), original.get(1).operationType(),
				original.get(1).amountCents(), original.get(1).balanceAfterCents(),
				original.get(1).description(), 2, original.get(1).createdAt()));
		when(ledgerMapper.insertEntries(anyList())).thenThrow(duplicate);
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(mixed);

		assertThatThrownBy(() -> service.post(command()))
				.isInstanceOfSatisfying(AccountingException.class, ex -> {
					assertThat(ex.code()).isEqualTo(ErrorCode.POSTING_KEY_CONFLICT);
					assertThat(ex.getCause()).isSameAs(duplicate);
				});
	}

	@Test
	void preChecagemVisivelDevolveDuplicataSemInsertMesmoSemSaldo() {
		stubCheckingDebitSemSaldo();
		List<LedgerEntry> original = entries(EVENT, "post-orig", 100L, DESCRIPTION);
		when(ledgerMapper.findEntriesByPostingKeys(anyList())).thenReturn(original);
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(original);

		PostingResult replay = service.post(command());

		assertThat(replay.duplicate()).isTrue();
		assertThat(replay.postingId()).isEqualTo("post-orig");
		verify(ledgerMapper, never()).insertEntries(anyList());
		verify(balanceMapper, never()).update(any());
	}

	@Test
	void preChecagemVisivelComConteudoDivergenteEConflitoSemInsert() {
		stubSystemDebit();
		List<LedgerEntry> original = entries(EVENT, "post-orig", 100L, "outra descrição");
		when(ledgerMapper.findEntriesByPostingKeys(anyList())).thenReturn(original);
		when(ledgerMapper.lockEntriesByPostingKeys(anyList())).thenReturn(original);

		assertThatThrownBy(() -> service.post(command()))
				.satisfies(ex -> assertCode(ex, ErrorCode.POSTING_KEY_CONFLICT));
		verify(ledgerMapper, never()).insertEntries(anyList());
	}

	@Test
	void lockBalancesOrdenaEDeduplicaIdsERetornaNaMesmaOrdem() {
		when(balanceMapper.lockBalancesForUpdate(List.of(1L, 2L, 5L))).thenReturn(List.of(
				new Balance(1L, 100L, 0L, 0L, 0L, 0L),
				new Balance(2L, 0L, 500L, 200L, 50L, 1L),
				new Balance(5L, 300L, 0L, 0L, 0L, 2L)));

		List<BalanceView> result = service.lockBalances(List.of(5L, 2L, 5L, 1L));

		verify(balanceMapper).lockBalancesForUpdate(List.of(1L, 2L, 5L));
		assertThat(result).containsExactly(
				new BalanceView(1L, 100L, 0L, 0L, 0L),
				new BalanceView(2L, 0L, 500L, 200L, 50L),
				new BalanceView(5L, 300L, 0L, 0L, 0L));
	}

	@Test
	void lockBalancesComSaldoAusenteLancaIllegalStateException() {
		when(balanceMapper.lockBalancesForUpdate(List.of(1L, 2L))).thenReturn(List.of(balance(1L, 100L)));

		assertThatThrownBy(() -> service.lockBalances(List.of(2L, 1L)))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Registro de saldo ausente");
	}
}
