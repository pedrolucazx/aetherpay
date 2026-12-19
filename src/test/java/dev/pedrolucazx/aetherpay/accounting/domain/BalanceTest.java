package dev.pedrolucazx.aetherpay.accounting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class BalanceTest {

	private static Balance balance(long available, long limit, long used, long reserved) {
		return new Balance(1L, available, limit, used, reserved, 0L);
	}

	@Test
	void checkingDebitReduzECreditAumenta() {
		var afterDebit = balance(1000, 0, 0, 0).apply(AccountKind.CHECKING, AccountStatus.ACTIVE, EntryType.DEBIT, 300, OperationType.PURCHASE_CAPTURE);
		assertThat(afterDebit.balance().availableCents()).isEqualTo(700);
		assertThat(afterDebit.balanceAfterCents()).isEqualTo(700);

		var afterCredit = afterDebit.balance().apply(AccountKind.CHECKING, AccountStatus.ACTIVE, EntryType.CREDIT, 50, OperationType.REFUND);
		assertThat(afterCredit.balance().availableCents()).isEqualTo(750);
		assertThat(afterCredit.balanceAfterCents()).isEqualTo(750);
	}

	@Test
	void checkingNaoPodeFicarNegativa() {
		assertThatThrownBy(() -> balance(100, 0, 0, 0).apply(AccountKind.CHECKING, AccountStatus.ACTIVE, EntryType.DEBIT, 101, OperationType.PURCHASE_CAPTURE))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT));
	}

	@Test
	void systemAceitaSaldoNegativo() {
		var applied = balance(0, 0, 0, 0).apply(AccountKind.SYSTEM, AccountStatus.ACTIVE, EntryType.DEBIT, 500, OperationType.SETTLEMENT_PAYOUT);
		assertThat(applied.balance().availableCents()).isEqualTo(-500);
		assertThat(applied.balanceAfterCents()).isEqualTo(-500);
	}

	@Test
	void merchantNegativoSoNasOperacoesPermitidas() {
		for (var op : new OperationType[] {OperationType.CHARGEBACK_CLAWBACK, OperationType.CHARGEBACK_FEE, OperationType.REFUND}) {
			var applied = balance(0, 0, 0, 0).apply(AccountKind.MERCHANT, AccountStatus.ACTIVE, EntryType.DEBIT, 100, op);
			assertThat(applied.balance().availableCents()).isEqualTo(-100);
		}
		assertThatThrownBy(() -> balance(0, 0, 0, 0).apply(AccountKind.MERCHANT, AccountStatus.ACTIVE, EntryType.DEBIT, 100, OperationType.SETTLEMENT_PAYOUT))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT));
	}

	@Test
	void cartaoDebitAumentaUsadoECreditReduz() {
		var afterDebit = balance(0, 1000, 0, 0).apply(AccountKind.CREDIT_CARD, AccountStatus.ACTIVE, EntryType.DEBIT, 400, OperationType.PURCHASE_CAPTURE);
		assertThat(afterDebit.balance().creditUsedCents()).isEqualTo(400);
		assertThat(afterDebit.balanceAfterCents()).isEqualTo(400);

		var afterCredit = afterDebit.balance().apply(AccountKind.CREDIT_CARD, AccountStatus.ACTIVE, EntryType.CREDIT, 100, OperationType.REFUND);
		assertThat(afterCredit.balance().creditUsedCents()).isEqualTo(300);
		assertThat(afterCredit.balanceAfterCents()).isEqualTo(300);
	}

	@Test
	void cartaoRespeitaLimiteComReserva() {
		assertThatThrownBy(() -> balance(0, 1000, 0, 200).apply(AccountKind.CREDIT_CARD, AccountStatus.ACTIVE, EntryType.DEBIT, 801, OperationType.PURCHASE_CAPTURE))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT));
	}

	@Test
	void cartaoCreditoMaiorQueUsadoRejeitado() {
		assertThatThrownBy(() -> balance(0, 1000, 100, 0).apply(AccountKind.CREDIT_CARD, AccountStatus.ACTIVE, EntryType.CREDIT, 101, OperationType.REFUND))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CREDIT_EXCEEDS_USED));
	}

	@Test
	void overflowViraAmountOverflow() {
		assertThatThrownBy(() -> balance(Long.MAX_VALUE, 0, 0, 0).apply(AccountKind.CHECKING, AccountStatus.ACTIVE, EntryType.CREDIT, 1, OperationType.REFUND))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.AMOUNT_OVERFLOW));
	}

	@Test
	void overflowEmSubtractExactNoDebitoTambemViraAmountOverflow() {
		assertThatThrownBy(() -> balance(Long.MIN_VALUE, 0, 0, 0)
				.apply(AccountKind.SYSTEM, AccountStatus.ACTIVE, EntryType.DEBIT, 1, OperationType.SETTLEMENT_PAYOUT))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.AMOUNT_OVERFLOW));
	}

	@Test
	void overflowEmCreditUsedNoCartaoViraAmountOverflow() {
		assertThatThrownBy(() -> balance(0, Long.MAX_VALUE, Long.MAX_VALUE, 0)
				.apply(AccountKind.CREDIT_CARD, AccountStatus.ACTIVE, EntryType.DEBIT, 1, OperationType.PURCHASE_CAPTURE))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.AMOUNT_OVERFLOW));
	}

	@Test
	void overflowEmUsedMaisReservedNoCartaoViraAmountOverflow() {
		assertThatThrownBy(() -> balance(0, Long.MAX_VALUE, 0, Long.MAX_VALUE)
				.apply(AccountKind.CREDIT_CARD, AccountStatus.ACTIVE, EntryType.DEBIT, 1, OperationType.PURCHASE_CAPTURE))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.AMOUNT_OVERFLOW));
	}

	@Test
	void statusBloqueadoRecusaDebitEmCheckingECartaoEAceitaCredit() {
		assertThatThrownBy(() -> balance(1000, 0, 0, 0).apply(AccountKind.CHECKING, AccountStatus.BLOCKED, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.ACCOUNT_NOT_ACTIVE));
		assertThatThrownBy(() -> balance(0, 1000, 0, 0).apply(AccountKind.CREDIT_CARD, AccountStatus.SUSPENDED, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.ACCOUNT_NOT_ACTIVE));

		var credit = balance(1000, 0, 0, 0).apply(AccountKind.CHECKING, AccountStatus.BLOCKED, EntryType.CREDIT, 100, OperationType.REFUND);
		assertThat(credit.balance().availableCents()).isEqualTo(1100);
	}

	@Test
	void statusBloqueadoAceitaTudoEmMerchantESystem() {
		assertThat(balance(0, 0, 0, 0).apply(AccountKind.MERCHANT, AccountStatus.BLOCKED, EntryType.DEBIT, 100, OperationType.CHARGEBACK_CLAWBACK).balance().availableCents()).isEqualTo(-100);
		assertThat(balance(0, 0, 0, 0).apply(AccountKind.SYSTEM, AccountStatus.SUSPENDED, EntryType.DEBIT, 100, OperationType.SETTLEMENT_PAYOUT).balance().availableCents()).isEqualTo(-100);
	}

	@Test
	void entradasNulasRejeitadasComInvalidPostingSemNullPointer() {
		for (Runnable call : java.util.List.<Runnable>of(
				() -> balance(0, 0, 0, 0).apply(null, AccountStatus.ACTIVE, EntryType.DEBIT, 100, OperationType.REFUND),
				() -> balance(0, 0, 0, 0).apply(AccountKind.MERCHANT, null, EntryType.DEBIT, 100, OperationType.REFUND),
				() -> balance(0, 0, 0, 0).apply(AccountKind.MERCHANT, AccountStatus.ACTIVE, null, 100, OperationType.REFUND),
				() -> balance(0, 0, 0, 0).apply(AccountKind.MERCHANT, AccountStatus.ACTIVE, EntryType.DEBIT, 100, null))) {
			assertThatThrownBy(call::run)
					.isInstanceOfSatisfying(AccountingException.class,
							e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
		}
	}
}
