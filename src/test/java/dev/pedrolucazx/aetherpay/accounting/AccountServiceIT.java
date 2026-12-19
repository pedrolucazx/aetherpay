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

class AccountServiceIT extends MySqlIntegrationIT {

	@Autowired AccountService accountService;
	@Autowired DataSource dataSource;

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
}
