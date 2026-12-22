package dev.pedrolucazx.aetherpay.accounting.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import dev.pedrolucazx.aetherpay.accounting.domain.Account;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountStatus;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.Balance;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.repository.AccountMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.BalanceMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.LedgerMapper;

class AccountServiceTest {
	private final AccountMapper accountMapper = mock(AccountMapper.class);
	private final BalanceMapper balanceMapper = mock(BalanceMapper.class);
	private final LedgerMapper ledgerMapper = mock(LedgerMapper.class);
	private final AccountService service = new AccountService(accountMapper, balanceMapper, ledgerMapper);

	private static CreateAccountCommand command(String externalId, String owner) {
		return new CreateAccountCommand(externalId, owner, AccountKind.CHECKING, null, null, null);
	}

	private static Account existing(String externalId, String owner) {
		return new Account(10L, externalId, owner,
				dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.CHECKING, null, AccountStatus.ACTIVE,
				null, null);
	}

	private static Balance balance(long accountId) {
		return new Balance(accountId, 0L, 0L, 0L, 0L, 0L);
	}

	private static DuplicateKeyException externalIdDuplicate() {
		return new DuplicateKeyException("Duplicate entry 'ext-1' for key 'accounts.external_id'");
	}

	@Test
	void duplicateKeyDeOutraConstraintERelancadaSemClassificar() {
		DuplicateKeyException unexpected = new DuplicateKeyException(
				"Duplicate entry 'x' for key 'accounts.uk_outra'");
		when(accountMapper.insert(any())).thenThrow(unexpected);

		assertThatThrownBy(() -> service.create(command("ext-1", "owner-1")))
				.isSameAs(unexpected);
		verify(accountMapper, never()).findByExternalIdForShare(anyString());
		verify(balanceMapper, never()).insert(any());
	}

	@Test
	void duplicataSemContaVisivelViraErroInternoComCausa() {
		DuplicateKeyException duplicate = externalIdDuplicate();
		when(accountMapper.insert(any())).thenThrow(duplicate);
		when(accountMapper.findByExternalIdForShare("ext-1")).thenReturn(null);

		assertThatThrownBy(() -> service.create(command("ext-1", "owner-1")))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Conta existente não encontrada")
				.hasCause(duplicate);
	}

	@Test
	void duplicataSemSaldoVisivelViraErroInternoComCausa() {
		DuplicateKeyException duplicate = externalIdDuplicate();
		when(accountMapper.insert(any())).thenThrow(duplicate);
		when(accountMapper.findByExternalIdForShare("ext-1")).thenReturn(existing("ext-1", "owner-1"));
		when(balanceMapper.findByAccountIdForShare(10L)).thenReturn(null);

		assertThatThrownBy(() -> service.create(command("ext-1", "owner-1")))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Registro de saldo ausente")
				.hasCause(duplicate);
	}

	@Test
	void duplicataComMesmoPayloadDevolveExistenteSemInserirSaldo() {
		when(accountMapper.insert(any())).thenThrow(externalIdDuplicate());
		when(accountMapper.findByExternalIdForShare("ext-1")).thenReturn(existing("ext-1", "owner-1"));
		when(balanceMapper.findByAccountIdForShare(10L)).thenReturn(balance(10L));

		AccountView view = service.create(command("ext-1", "owner-1"));

		assertThat(view.created()).isFalse();
		assertThat(view.externalId()).isEqualTo("ext-1");
		assertThat(view.availableBalanceCents()).isZero();
		verify(balanceMapper, never()).insert(any());
	}

	@Test
	void duplicataComPayloadDivergenteEConflitoComCausaEncadeada() {
		DuplicateKeyException duplicate = externalIdDuplicate();
		when(accountMapper.insert(any())).thenThrow(duplicate);
		when(accountMapper.findByExternalIdForShare("ext-1")).thenReturn(existing("ext-1", "owner-1"));
		when(balanceMapper.findByAccountIdForShare(10L)).thenReturn(balance(10L));

		assertThatThrownBy(() -> service.create(command("ext-1", "owner-2")))
				.isInstanceOfSatisfying(AccountingException.class, ex -> {
					assertThat(ex.code()).isEqualTo(ErrorCode.EXTERNAL_ID_CONFLICT);
					assertThat(ex.getCause()).isSameAs(duplicate);
				});
	}

	@Test
	void insertDeContaComZeroLinhasViraErroInterno() {
		when(accountMapper.insert(any())).thenReturn(0);

		assertThatThrownBy(() -> service.create(command("ext-1", "owner-1")))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Inserção de conta afetou 0 linhas");
		verify(balanceMapper, never()).insert(any());
	}

	@Test
	void contaNaoEncontradaAposInsertViraErroInterno() {
		when(accountMapper.insert(any())).thenReturn(1);
		when(accountMapper.findByExternalId("ext-1")).thenReturn(null);

		assertThatThrownBy(() -> service.create(command("ext-1", "owner-1")))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Conta não encontrada após inserção");
		verify(balanceMapper, never()).insert(any());
	}

	@Test
	void insertDeSaldoComZeroLinhasViraErroInterno() {
		when(accountMapper.insert(any())).thenReturn(1);
		when(accountMapper.findByExternalId("ext-1")).thenReturn(existing("ext-1", "owner-1"));
		when(balanceMapper.insert(any())).thenReturn(0);

		assertThatThrownBy(() -> service.create(command("ext-1", "owner-1")))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Inserção de saldo afetou 0 linhas");
	}

	@Test
	void balanceDeContaInexistenteRetornaAccountNotFoundSemLerSaldo() {
		when(accountMapper.findById(99L)).thenReturn(null);

		assertThatThrownBy(() -> service.balance(99L))
				.isInstanceOfSatisfying(AccountingException.class,
						ex -> assertThat(ex.code()).isEqualTo(ErrorCode.ACCOUNT_NOT_FOUND));
		verify(balanceMapper, never()).findByAccountId(anyLong());
	}

	@Test
	void balanceComRegistroDeSaldoAusenteViraErroInterno() {
		when(accountMapper.findById(10L)).thenReturn(existing("ext-1", "owner-1"));
		when(balanceMapper.findByAccountId(10L)).thenReturn(null);

		assertThatThrownBy(() -> service.balance(10L))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Registro de saldo ausente");
	}

	@Test
	void getComRegistroDeSaldoAusenteViraErroInterno() {
		when(accountMapper.findByExternalId("ext-1")).thenReturn(existing("ext-1", "owner-1"));
		when(balanceMapper.findByAccountId(10L)).thenReturn(null);

		assertThatThrownBy(() -> service.get("ext-1"))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("Registro de saldo ausente");
	}

	@Test
	void findReferenceDeContaAtivaRetornaIdTipoEActiveTrue() {
		when(accountMapper.findByExternalId("ext-1")).thenReturn(existing("ext-1", "owner-1"));

		Optional<AccountReference> ref = service.findReference("ext-1");

		assertThat(ref).contains(new AccountReference(10L, AccountKind.CHECKING, true));
	}

	@Test
	void findReferenceDeContaBlockedOuSuspendedRetornaActiveFalse() {
		when(accountMapper.findByExternalId("blk-1")).thenReturn(new Account(
				11L, "blk-1", "owner-1", dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.CHECKING,
				null, AccountStatus.BLOCKED, null, null));
		when(accountMapper.findByExternalId("sus-1")).thenReturn(new Account(
				12L, "sus-1", "owner-1", dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.MERCHANT,
				null, AccountStatus.SUSPENDED, null, null));

		assertThat(service.findReference("blk-1")).contains(new AccountReference(11L, AccountKind.CHECKING, false));
		assertThat(service.findReference("sus-1")).contains(new AccountReference(12L, AccountKind.MERCHANT, false));
	}

	@Test
	void findReferenceDeContaInexistenteRetornaEmpty() {
		when(accountMapper.findByExternalId("missing-1")).thenReturn(null);

		assertThat(service.findReference("missing-1")).isEmpty();
	}

	@Test
	void findReferenceComExternalIdInvalidoLancaValidationError() {
		for (String invalid : new String[] { null, "", "com espaco", "..", "." }) {
			assertThatThrownBy(() -> service.findReference(invalid))
					.isInstanceOfSatisfying(AccountingException.class,
							ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
		}
		verifyNoInteractions(accountMapper);
	}
}
