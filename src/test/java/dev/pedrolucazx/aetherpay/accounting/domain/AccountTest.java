package dev.pedrolucazx.aetherpay.accounting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AccountTest {

	@Test
	void checkingValidoPassa() {
		var account = Account.open("acc-1", "cli-1", AccountKind.CHECKING, null, null, null);
		assertThat(account.externalId()).isEqualTo("acc-1");
		assertThat(account.kind()).isEqualTo(AccountKind.CHECKING);
		assertThat(account.status()).isEqualTo(AccountStatus.ACTIVE);
	}

	@Test
	void cartaoValidoPassa() {
		var account = Account.open("acc-card", "cli-1", AccountKind.CREDIT_CARD, 500000L, 10, 20);
		assertThat(account.statementClosingDay()).isEqualTo(10);
		assertThat(account.statementDueDay()).isEqualTo(20);
	}

	@Test
	void sistemaNaoECriavel() {
		assertThatThrownBy(() -> Account.open("SYSTEM:X", "cli-1", AccountKind.SYSTEM, null, null, null))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
	}

	@Test
	void externalIdForaDoPadraoRejeitado() {
		assertThatThrownBy(() -> Account.open("acc com espaço", "cli-1", AccountKind.CHECKING, null, null, null))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> Account.open("a".repeat(65), "cli-1", AccountKind.CHECKING, null, null, null))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
	}

	@Test
	void ownerObrigatorio() {
		assertThatThrownBy(() -> Account.open("acc-1", " ", AccountKind.CHECKING, null, null, null))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> Account.open("acc-1", "o".repeat(65), AccountKind.CHECKING, null, null, null))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
	}

	@Test
	void cartaoExigeLimiteEDias() {
		assertThatThrownBy(() -> Account.open("acc-card", "cli-1", AccountKind.CREDIT_CARD, null, 10, 20))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> Account.open("acc-card", "cli-1", AccountKind.CREDIT_CARD, 1000L, null, 20))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
	}

	@Test
	void diaForaDe1a28Rejeitado() {
		assertThatThrownBy(() -> Account.open("acc-card", "cli-1", AccountKind.CREDIT_CARD, 1000L, 0, 20))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> Account.open("acc-card", "cli-1", AccountKind.CREDIT_CARD, 1000L, 10, 29))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
	}

	@Test
	void limiteNegativoRejeitado() {
		assertThatThrownBy(() -> Account.open("acc-card", "cli-1", AccountKind.CREDIT_CARD, -1L, 10, 20))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
	}

	@Test
	void camposDeCartaoEmOutrosTiposRejeitados() {
		assertThatThrownBy(() -> Account.open("acc-1", "cli-1", AccountKind.CHECKING, 1000L, null, null))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
		assertThatThrownBy(() -> Account.open("acc-2", "cli-1", AccountKind.MERCHANT, null, 10, null))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
	}

	@Test
	void externalIdPontoBarraDuplaEEspacoFinalRejeitados() {
		for (String id : new String[] {".", "..", "acc-1 ", " acc-1", "acc-1\n"}) {
			assertThatThrownBy(() -> Account.requireValidExternalId(id))
					.isInstanceOfSatisfying(AccountingException.class,
							e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
			assertThatThrownBy(() -> Account.open(id, "cli-1", AccountKind.CHECKING, null, null, null))
					.isInstanceOfSatisfying(AccountingException.class,
							e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
		}
		assertThat(Account.requireValidExternalId("a.b")).isEqualTo("a.b");
	}
}
