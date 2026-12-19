package dev.pedrolucazx.aetherpay.accounting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import dev.pedrolucazx.aetherpay.accounting.domain.Account;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountStatus;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.Balance;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.domain.SystemCode;
import dev.pedrolucazx.aetherpay.accounting.service.AccountService;
import dev.pedrolucazx.aetherpay.accounting.service.AccountView;
import dev.pedrolucazx.aetherpay.accounting.service.BalanceView;
import dev.pedrolucazx.aetherpay.accounting.service.CreateAccountCommand;
import dev.pedrolucazx.aetherpay.accounting.service.EntryType;
import dev.pedrolucazx.aetherpay.accounting.service.LedgerEntryView;
import dev.pedrolucazx.aetherpay.accounting.service.LedgerPage;
import dev.pedrolucazx.aetherpay.accounting.service.OperationType;
import dev.pedrolucazx.aetherpay.accounting.service.PostingCommand;
import dev.pedrolucazx.aetherpay.accounting.service.PostingService;
import dev.pedrolucazx.aetherpay.accounting.service.PostingResult;

class AccountServiceIT extends MySqlIntegrationIT {

	@Autowired AccountService accountService;
	@Autowired PostingService postingService;
	@Autowired DataSource dataSource;
	@Autowired TransactionTemplate transactionTemplate;

	private static String externalId(String prefix) {
		return prefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}

	private static void assertCode(Throwable ex, ErrorCode code) {
		assertThat(ex).isInstanceOfSatisfying(AccountingException.class,
				e -> assertThat(e.code()).isEqualTo(code));
	}

	private long count(String sql, Object... params) throws Exception {
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(sql)) {
			for (int i = 0; i < params.length; i++) {
				ps.setObject(i + 1, params[i]);
			}
			try (ResultSet rs = ps.executeQuery()) {
				rs.next();
				return rs.getLong(1);
			}
		}
	}

	private static CreateAccountCommand checking(String externalId) {
		return new CreateAccountCommand(externalId, "cli-1",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CHECKING, null, null, null);
	}

	@Test
	void criaCheckingEMerchantAtivosComSaldoZero() throws Exception {
		String checkingId = externalId("chk");
		AccountView checking = accountService.create(checking(checkingId));
		assertThat(checking.created()).isTrue();
		assertThat(checking.externalId()).isEqualTo(checkingId);
		assertThat(checking.ownerExternalId()).isEqualTo("cli-1");
		assertThat(checking.kind().name()).isEqualTo("CHECKING");
		assertThat(checking.status()).isEqualTo("ACTIVE");
		assertThat(checking.availableBalanceCents()).isZero();
		assertThat(checking.creditLimitCents()).isNull();
		assertThat(checking.creditUsedCents()).isNull();
		assertThat(checking.creditReservedCents()).isNull();
		assertThat(checking.statementClosingDay()).isNull();
		assertThat(checking.statementDueDay()).isNull();

		Account stored = accountMapper.findByExternalId(checkingId);
		assertThat(stored.kind()).isEqualTo(AccountKind.CHECKING);
		assertThat(stored.status()).isEqualTo(AccountStatus.ACTIVE);
		Balance balance = balanceMapper.findByAccountId(stored.id());
		assertThat(balance.availableCents()).isZero();
		assertThat(balance.creditLimitCents()).isZero();

		String merchantId = externalId("mer");
		AccountView merchant = accountService.create(new CreateAccountCommand(merchantId, "cli-2",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.MERCHANT, null, null, null));
		assertThat(merchant.created()).isTrue();
		assertThat(merchant.kind().name()).isEqualTo("MERCHANT");
		assertThat(merchant.status()).isEqualTo("ACTIVE");
		assertThat(merchant.availableBalanceCents()).isZero();
	}

	@Test
	void criaCartaoComLimiteZeadoEDias() {
		String cardId = externalId("card");
		AccountView card = accountService.create(new CreateAccountCommand(cardId, "cli-3",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CREDIT_CARD, 500000L, 10, 20));

		assertThat(card.created()).isTrue();
		assertThat(card.kind().name()).isEqualTo("CREDIT_CARD");
		assertThat(card.availableBalanceCents()).isNull();
		assertThat(card.creditLimitCents()).isEqualTo(500000L);
		assertThat(card.creditUsedCents()).isZero();
		assertThat(card.creditReservedCents()).isZero();
		assertThat(card.statementClosingDay()).isEqualTo(10);
		assertThat(card.statementDueDay()).isEqualTo(20);

		Account stored = accountMapper.findByExternalId(cardId);
		Balance balance = balanceMapper.findByAccountId(stored.id());
		assertThat(balance.creditLimitCents()).isEqualTo(500000L);
		assertThat(balance.creditUsedCents()).isZero();
		assertThat(balance.creditReservedCents()).isZero();
	}

	@Test
	void repetirMesmoPayloadDevolveExistenteSemCriarOutra() throws Exception {
		String cardId = externalId("idem");
		CreateAccountCommand command = new CreateAccountCommand(cardId, "cli-3",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CREDIT_CARD, 100000L, 5, 15);
		AccountView first = accountService.create(command);
		String dbId = accountMapper.findByExternalId(cardId).externalId();

		AccountView second = accountService.create(command);

		assertThat(second.created()).isFalse();
		assertThat(second.externalId()).isEqualTo(first.externalId());
		assertThat(second.kind()).isEqualTo(first.kind());
		assertThat(second.creditLimitCents()).isEqualTo(100000L);
		assertThat(second.creditUsedCents()).isZero();
		assertThat(second.creditReservedCents()).isZero();
		assertThat(second.statementClosingDay()).isEqualTo(5);
		assertThat(second.statementDueDay()).isEqualTo(15);
		assertThat(accountMapper.findByExternalId(cardId).externalId()).isEqualTo(dbId);
		assertThat(count("SELECT COUNT(*) FROM accounts WHERE external_id = ?", cardId)).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM balance_records b JOIN accounts a ON a.id = b.account_id WHERE a.external_id = ?", cardId))
				.isEqualTo(1);
	}

	@Test
	void repetirMesmoExternalIdComPayloadDivergenteEConflito() throws Exception {
		String id = externalId("conf");
		CreateAccountCommand original = new CreateAccountCommand(id, "cli-1",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CHECKING, null, null, null);
		accountService.create(original);

		assertThatThrownBy(() -> accountService.create(new CreateAccountCommand(id, "cli-2",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CHECKING, null, null, null)))
				.satisfies(ex -> assertCode(ex, ErrorCode.EXTERNAL_ID_CONFLICT));
		assertThatThrownBy(() -> accountService.create(new CreateAccountCommand(id, "cli-1",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.MERCHANT, null, null, null)))
				.satisfies(ex -> assertCode(ex, ErrorCode.EXTERNAL_ID_CONFLICT));

		String cardId = externalId("confcard");
		accountService.create(new CreateAccountCommand(cardId, "cli-1",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CREDIT_CARD, 1000L, 10, 20));
		assertThatThrownBy(() -> accountService.create(new CreateAccountCommand(cardId, "cli-1",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CREDIT_CARD, 2000L, 10, 20)))
				.satisfies(ex -> assertCode(ex, ErrorCode.EXTERNAL_ID_CONFLICT));
		assertThatThrownBy(() -> accountService.create(new CreateAccountCommand(cardId, "cli-1",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CREDIT_CARD, 1000L, 11, 20)))
				.satisfies(ex -> assertCode(ex, ErrorCode.EXTERNAL_ID_CONFLICT));
		assertThat(count("SELECT COUNT(*) FROM accounts WHERE external_id = ?", id)).isEqualTo(1);
		assertThat(accountMapper.findByExternalId(cardId).statementClosingDay()).isEqualTo(10);
	}

	@Test
	void externalIdComPrefixoSystemExistenteEConflito() {
		assertThatThrownBy(() -> accountService.create(new CreateAccountCommand("SYSTEM:PIX_CLEARING", "cli-1",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CHECKING, null, null, null)))
				.satisfies(ex -> assertCode(ex, ErrorCode.EXTERNAL_ID_CONFLICT));
	}

	@Test
	void criarContaSystemPorComandoEValidacao() throws Exception {
		String id = externalId("sys");
		assertThatThrownBy(() -> accountService.create(new CreateAccountCommand(id, "cli-1",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.SYSTEM, null, null, null)))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThat(count("SELECT COUNT(*) FROM accounts WHERE external_id = ?", id)).isZero();
	}

	@Test
	void corridaDeDuasCriacoesIguaisProduzUmaConta() throws Exception {
		String id = externalId("race");
		CreateAccountCommand command = checking(id);
		int threads = 2;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<AccountView>> futures = new ArrayList<>();
		List<AccountView> results = new ArrayList<>();
		try {
			for (int t = 0; t < threads; t++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					return accountService.create(command);
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			for (Future<AccountView> future : futures) {
				results.add(future.get(30, TimeUnit.SECONDS));
			}
		} finally {
			pool.shutdownNow();
		}

		assertThat(results).hasSize(threads);
		assertThat(results).allSatisfy(r -> assertThat(r.externalId()).isEqualTo(id));
		assertThat(results.stream().filter(AccountView::created).count()).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM accounts WHERE external_id = ?", id)).isEqualTo(1);
		long accountId = accountMapper.findByExternalId(id).id();
		assertThat(count("SELECT COUNT(*) FROM balance_records WHERE account_id = ?", accountId)).isEqualTo(1);
	}

	@Test
	void createIdempotenteDentroDeTransacaoComSnapshotAntigoVeContaCommitadaPorFora() throws Exception {
		String id = externalId("snap");
		CreateAccountCommand command = checking(id);
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			transactionTemplate.executeWithoutResult(status -> {
				// Fixa o snapshot REPEATABLE READ antes de a conta existir.
				assertThat(accountMapper.findByExternalId(id)).isNull();
				try {
					Future<AccountView> winner = pool.submit(() -> accountService.create(command));
					assertThat(winner.get(30, TimeUnit.SECONDS).created()).isTrue();
				} catch (Exception ex) {
					throw new IllegalStateException(ex);
				}
				AccountView replay = accountService.create(command);
				assertThat(replay.created()).isFalse();
				assertThat(replay.externalId()).isEqualTo(id);
				assertThat(replay.ownerExternalId()).isEqualTo("cli-1");
			});
		} finally {
			pool.shutdownNow();
		}
		assertThat(count("SELECT COUNT(*) FROM accounts WHERE external_id = ?", id)).isEqualTo(1);
	}

	@Test
	void systemAccountIdDevolveIdDoSeedPorCodigo() {
		for (SystemCode code : SystemCode.values()) {
			dev.pedrolucazx.aetherpay.accounting.service.SystemCode serviceCode =
					dev.pedrolucazx.aetherpay.accounting.service.SystemCode.valueOf(code.name());
			long id = accountService.systemAccountId(serviceCode);
			assertThat(id).isEqualTo(accountMapper.findSystemAccountId(code));
			Account account = accountMapper.findById(id);
			assertThat(account.kind()).isEqualTo(AccountKind.SYSTEM);
			assertThat(account.systemCode()).isEqualTo(code);
			assertThat(account.externalId()).isEqualTo("SYSTEM:" + code.name());
			assertThat(account.status()).isEqualTo(AccountStatus.ACTIVE);
		}
	}

	@Test
	void balanceDevolveSaldoDaLoja() {
		String id = externalId("bal");
		AccountView created = accountService.create(checking(id));
		Account stored = accountMapper.findByExternalId(id);

		BalanceView balance = accountService.balance(stored.id());

		assertThat(balance.accountId()).isEqualTo(stored.id());
		assertThat(balance.availableBalanceCents()).isZero();
		assertThat(balance.creditLimitCents()).isZero();
		assertThat(balance.creditUsedCents()).isZero();
		assertThat(balance.creditReservedCents()).isZero();
		assertThat(created.created()).isTrue();
	}

	private PostingResult postPixReceipt(long clearing, long accountId, long amount, String eventId) {
		return postingService.post(new PostingCommand(eventId, "extrato", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, amount, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c", accountId, EntryType.CREDIT, amount, OperationType.PIX_RECEIPT))));
	}

	@Test
	void extratoListaEmOrdemDeterministicaEPaginadaEValoresPorPerna() {
		String id = externalId("ext");
		accountService.create(checking(id));
		long accountId = accountMapper.findByExternalId(id).id();
		long clearing = accountService.systemAccountId(
				dev.pedrolucazx.aetherpay.accounting.service.SystemCode.PIX_CLEARING);

		postPixReceipt(clearing, accountId, 100, externalId("evt"));
		postPixReceipt(clearing, accountId, 200, externalId("evt"));
		postPixReceipt(clearing, accountId, 300, externalId("evt"));

		AccountView view = accountService.get(id);
		assertThat(view.created()).isFalse();
		assertThat(view.externalId()).isEqualTo(id);
		assertThat(view.kind().name()).isEqualTo("CHECKING");
		assertThat(view.status()).isEqualTo("ACTIVE");
		assertThat(view.availableBalanceCents()).isEqualTo(600L);
		assertThat(view.creditLimitCents()).isNull();
		assertThat(view.creditUsedCents()).isNull();
		assertThat(view.creditReservedCents()).isNull();

		LedgerPage all = accountService.ledger(id, 0, 50);
		assertThat(all.page()).isZero();
		assertThat(all.size()).isEqualTo(50);
		assertThat(all.hasNext()).isFalse();
		assertThat(all.items()).hasSize(3);
		assertThat(all.items()).extracting(LedgerEntryView::amountCents).containsExactly(100L, 200L, 300L);
		assertThat(all.items()).extracting(LedgerEntryView::balanceAfterCents).containsExactly(100L, 300L, 600L);
		assertThat(all.items()).allSatisfy(item -> {
			assertThat(item.entryUuid()).isNotBlank();
			assertThat(item.postingId()).isNotBlank();
			assertThat(item.postingKey()).endsWith(":c");
			assertThat(item.entryType()).isEqualTo(EntryType.CREDIT);
			assertThat(item.operationType()).isEqualTo(OperationType.PIX_RECEIPT);
			assertThat(item.description()).isEqualTo("extrato");
			assertThat(item.createdAt()).isNotNull();
		});
		assertThat(all.items()).extracting(LedgerEntryView::postingId).doesNotHaveDuplicates();
		assertThat(all.items().get(2).balanceAfterCents()).isEqualTo(view.availableBalanceCents());

		LedgerPage first = accountService.ledger(id, 0, 2);
		assertThat(first.page()).isZero();
		assertThat(first.size()).isEqualTo(2);
		assertThat(first.hasNext()).isTrue();
		assertThat(first.items()).extracting(LedgerEntryView::amountCents).containsExactly(100L, 200L);

		LedgerPage second = accountService.ledger(id, 1, 2);
		assertThat(second.page()).isEqualTo(1);
		assertThat(second.hasNext()).isFalse();
		assertThat(second.items()).extracting(LedgerEntryView::amountCents).containsExactly(300L);

		List<LedgerEntryView> concatenated = new ArrayList<>(first.items());
		concatenated.addAll(second.items());
		assertThat(concatenated).extracting(LedgerEntryView::entryUuid)
				.containsExactlyElementsOf(all.items().stream().map(LedgerEntryView::entryUuid).toList());
	}

	@Test
	void extratoDeCartaoUsaCreditUsedComoBalanceAfterEGetDoCartaoTemSaldosDeCredito() {
		String id = externalId("cardext");
		accountService.create(new CreateAccountCommand(id, "cli-1",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CREDIT_CARD, 5000L, 10, 20));
		long cardId = accountMapper.findByExternalId(id).id();
		long clearing = accountService.systemAccountId(
				dev.pedrolucazx.aetherpay.accounting.service.SystemCode.PIX_CLEARING);

		postingService.post(new PostingCommand(externalId("evtcard"), "compra cartão", 1L, null, List.of(
				new PostingCommand.Leg("d", cardId, EntryType.DEBIT, 1200, OperationType.PURCHASE_CAPTURE),
				new PostingCommand.Leg("c", clearing, EntryType.CREDIT, 1200, OperationType.PURCHASE_CAPTURE))));

		AccountView view = accountService.get(id);
		assertThat(view.availableBalanceCents()).isNull();
		assertThat(view.creditLimitCents()).isEqualTo(5000L);
		assertThat(view.creditUsedCents()).isEqualTo(1200L);
		assertThat(view.creditReservedCents()).isZero();
		assertThat(view.statementClosingDay()).isEqualTo(10);
		assertThat(view.statementDueDay()).isEqualTo(20);

		LedgerPage page = accountService.ledger(id, 0, 50);
		assertThat(page.items()).hasSize(1);
		LedgerEntryView item = page.items().get(0);
		assertThat(item.entryType()).isEqualTo(EntryType.DEBIT);
		assertThat(item.operationType()).isEqualTo(OperationType.PURCHASE_CAPTURE);
		assertThat(item.amountCents()).isEqualTo(1200L);
		assertThat(item.balanceAfterCents()).isEqualTo(1200L);
		assertThat(page.items().get(page.items().size() - 1).balanceAfterCents()).isEqualTo(view.creditUsedCents());
	}

	@Test
	void contaSemLancamentosTemExtratoVazioEGetDeContaSystemFunciona() {
		String id = externalId("empty");
		accountService.create(checking(id));

		LedgerPage page = accountService.ledger(id, 0, 50);
		assertThat(page.items()).isEmpty();
		assertThat(page.page()).isZero();
		assertThat(page.size()).isEqualTo(50);
		assertThat(page.hasNext()).isFalse();

		AccountView system = accountService.get("SYSTEM:FEE_REVENUE");
		assertThat(system.kind().name()).isEqualTo("SYSTEM");
		assertThat(system.status()).isEqualTo("ACTIVE");
		assertThat(system.ownerExternalId()).isNull();
		assertThat(system.availableBalanceCents()).isNotNull();
		assertThat(system.creditLimitCents()).isNull();
		assertThat(system.creditUsedCents()).isNull();
		assertThat(system.creditReservedCents()).isNull();
	}

	@Test
	void contaInexistenteNoGetELedgerRetornaAccountNotFound() {
		String missing = externalId("missing");
		assertThatThrownBy(() -> accountService.get(missing))
				.satisfies(ex -> assertCode(ex, ErrorCode.ACCOUNT_NOT_FOUND));
		assertThatThrownBy(() -> accountService.ledger(missing, 0, 50))
				.satisfies(ex -> assertCode(ex, ErrorCode.ACCOUNT_NOT_FOUND));
	}

	@Test
	void paginaOuTamanhoForaDoIntervaloRetornaValidationError() {
		String id = externalId("pagerr");
		accountService.create(checking(id));

		assertThatThrownBy(() -> accountService.ledger(id, -1, 50))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.ledger(id, 10_001, 50))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.ledger(id, 0, 0))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.ledger(id, 0, 201))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.ledger(id, 0, -5))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
	}

	@Test
	void corridaDeCriacoesComPayloadsDivergentesTemUmaCriadaERestoConflito() throws Exception {
		String id = externalId("raceconf");
		CreateAccountCommand payloadA = new CreateAccountCommand(id, "cli-a",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CHECKING, null, null, null);
		CreateAccountCommand payloadB = new CreateAccountCommand(id, "cli-b",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CHECKING, null, null, null);
		int threads = 4;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Object>> futures = new ArrayList<>();
		try {
			for (int t = 0; t < threads; t++) {
				final CreateAccountCommand command = t % 2 == 0 ? payloadA : payloadB;
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					try {
						return accountService.create(command);
					} catch (AccountingException ex) {
						return ex;
					}
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<Object> outcomes = new ArrayList<>();
			for (Future<Object> future : futures) {
				outcomes.add(future.get(30, TimeUnit.SECONDS));
			}
			assertThat(outcomes.stream().filter(AccountView.class::isInstance)
					.map(AccountView.class::cast)
					.filter(AccountView::created)
					.count()).isEqualTo(1);
			// Threads com o mesmo payload do vencedor viram replay idempotente; o payload divergente conflita.
			assertThat(outcomes.stream().filter(AccountView.class::isInstance)
					.map(AccountView.class::cast)
					.filter(view -> !view.created())
					.count()).isEqualTo(threads / 2 - 1);
			assertThat(outcomes.stream().filter(AccountingException.class::isInstance)
					.map(AccountingException.class::cast)
					.filter(ex -> ex.code() == ErrorCode.EXTERNAL_ID_CONFLICT)
					.count()).isEqualTo(threads / 2);
		} finally {
			pool.shutdownNow();
		}
		assertThat(count("SELECT COUNT(*) FROM accounts WHERE external_id = ?", id)).isEqualTo(1);
		long accountId = accountMapper.findByExternalId(id).id();
		assertThat(count("SELECT COUNT(*) FROM balance_records WHERE account_id = ?", accountId)).isEqualTo(1);
	}

	@Test
	void validacoesDeEntradaRetornamValidationError() {
		assertThatThrownBy(() -> accountService.create(null))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.systemAccountId(null))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.get(null))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.get(" "))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.ledger(null, 0, 50))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.ledger(" ", 0, 50))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
	}

	@Test
	void balanceDeContaInexistenteRetornaAccountNotFound() {
		assertThatThrownBy(() -> accountService.balance(9_000_000_000L))
				.satisfies(ex -> assertCode(ex, ErrorCode.ACCOUNT_NOT_FOUND));
	}

	@Test
	void getDeContaRecemCriadaRefleteSaldoZeroETipo() {
		String cardId = externalId("getcard");
		accountService.create(new CreateAccountCommand(cardId, "cli-9",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CREDIT_CARD, 2500L, 3, 12));
		AccountView card = accountService.get(cardId);
		assertThat(card.ownerExternalId()).isEqualTo("cli-9");
		assertThat(card.kind().name()).isEqualTo("CREDIT_CARD");
		assertThat(card.availableBalanceCents()).isNull();
		assertThat(card.creditLimitCents()).isEqualTo(2500L);
		assertThat(card.creditUsedCents()).isZero();
		assertThat(card.creditReservedCents()).isZero();
		assertThat(card.statementClosingDay()).isEqualTo(3);
		assertThat(card.statementDueDay()).isEqualTo(12);
		assertThat(card.created()).isFalse();

		String chkId = externalId("getchk");
		accountService.create(checking(chkId));
		AccountView chk = accountService.get(chkId);
		assertThat(chk.availableBalanceCents()).isZero();
		assertThat(chk.creditLimitCents()).isNull();
		assertThat(chk.creditUsedCents()).isNull();
		assertThat(chk.creditReservedCents()).isNull();
	}

	@Test
	void externalIdComEspacoFinalNaoCasaComContaExistente() {
		accountService.create(new CreateAccountCommand("acc-x", "cli-x",
				dev.pedrolucazx.aetherpay.accounting.service.AccountKind.CHECKING, null, null, null));

		assertThatThrownBy(() -> accountService.get("acc-x ")).satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> accountService.ledger("acc-x ", 0, 10))
				.satisfies(ex -> assertCode(ex, ErrorCode.VALIDATION_ERROR));
		assertThat(accountService.get("acc-x").externalId()).isEqualTo("acc-x");
	}
}
