package dev.pedrolucazx.aetherpay.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

class TransactionTest {
	@Test
	void nasceInitiatedECapturaLevaACapturedComValorEData() {
		LocalDateTime capturedAt = LocalDateTime.of(2026, 12, 22, 12, 0, 0);
		Transaction initiated = Transaction.initiate(
				"tx-uuid-1", "key-1", 10L, 20L, PaymentMethod.DEBIT_CARD, 1, 2000L);

		assertThat(initiated.status()).isEqualTo(TransactionStatus.INITIATED);
		assertThat(initiated.capturedAmountCents()).isZero();
		assertThat(initiated.capturedAt()).isNull();

		Transaction captured = initiated.capture(capturedAt);

		assertThat(captured.status()).isEqualTo(TransactionStatus.CAPTURED);
		assertThat(captured.capturedAmountCents()).isEqualTo(2000L);
		assertThat(captured.capturedAt()).isEqualTo(capturedAt);
		assertThat(initiated.status()).isEqualTo(TransactionStatus.INITIATED);
	}

	@Test
	void capturarTransacaoRejectedOuJaCapturedLancaIllegalStateException() {
		LocalDateTime capturedAt = LocalDateTime.of(2026, 12, 22, 12, 0, 0);
		Transaction rejected = new Transaction(
				null, "tx-uuid-2", "key-2", 10L, 20L, PaymentMethod.DEBIT_CARD, 1,
				TransactionStatus.REJECTED, "INSUFFICIENT_FUNDS_OR_LIMIT", 2000L, 0L, null);
		Transaction captured = new Transaction(
				null, "tx-uuid-3", "key-3", 10L, 20L, PaymentMethod.DEBIT_CARD, 1,
				TransactionStatus.CAPTURED, null, 2000L, 2000L, capturedAt);

		assertThatThrownBy(() -> rejected.capture(capturedAt))
				.isInstanceOf(IllegalStateException.class);
		assertThat(rejected.status()).isEqualTo(TransactionStatus.REJECTED);

		assertThatThrownBy(() -> captured.capture(capturedAt.plusSeconds(1)))
				.isInstanceOf(IllegalStateException.class);
		assertThat(captured.capturedAt()).isEqualTo(capturedAt);
	}

	@Test
	void decisaoDebitoVerificaStatusAntesDoSaldoECapturaQuandoSaldoIgual() {
		LocalDateTime now = LocalDateTime.of(2026, 12, 22, 12, 0, 0);
		Transaction tx = Transaction.initiate(
				"tx-uuid-4", "key-4", 10L, 20L, PaymentMethod.DEBIT_CARD, 1, 2000L);

		Transaction buyerInactive = tx.decideDebit(false, true, 5000L, now);
		assertThat(buyerInactive.status()).isEqualTo(TransactionStatus.REJECTED);
		assertThat(buyerInactive.rejectionCode()).isEqualTo("ACCOUNT_NOT_ACTIVE");
		assertThat(buyerInactive.capturedAmountCents()).isZero();
		assertThat(buyerInactive.capturedAt()).isNull();

		Transaction merchantInactive = tx.decideDebit(true, false, 5000L, now);
		assertThat(merchantInactive.status()).isEqualTo(TransactionStatus.REJECTED);
		assertThat(merchantInactive.rejectionCode()).isEqualTo("ACCOUNT_NOT_ACTIVE");
		assertThat(merchantInactive.capturedAmountCents()).isZero();
		assertThat(merchantInactive.capturedAt()).isNull();

		Transaction bothProblems = tx.decideDebit(false, true, 100L, now);
		assertThat(bothProblems.status()).isEqualTo(TransactionStatus.REJECTED);
		assertThat(bothProblems.rejectionCode()).isEqualTo("ACCOUNT_NOT_ACTIVE");

		Transaction merchantInactiveWithoutFunds = tx.decideDebit(true, false, 100L, now);
		assertThat(merchantInactiveWithoutFunds.status()).isEqualTo(TransactionStatus.REJECTED);
		assertThat(merchantInactiveWithoutFunds.rejectionCode()).isEqualTo("ACCOUNT_NOT_ACTIVE");

		Transaction insufficient = tx.decideDebit(true, true, 1999L, now);
		assertThat(insufficient.status()).isEqualTo(TransactionStatus.REJECTED);
		assertThat(insufficient.rejectionCode()).isEqualTo("INSUFFICIENT_FUNDS_OR_LIMIT");
		assertThat(insufficient.capturedAmountCents()).isZero();
		assertThat(insufficient.capturedAt()).isNull();

		Transaction exact = tx.decideDebit(true, true, 2000L, now);
		assertThat(exact.status()).isEqualTo(TransactionStatus.CAPTURED);
		assertThat(exact.rejectionCode()).isNull();
		assertThat(exact.capturedAmountCents()).isEqualTo(2000L);
		assertThat(exact.capturedAt()).isEqualTo(now);
	}

	@Test
	void sameContentExigeIgualdadeDeTodosOsCamposDeConteudo() {
		Transaction tx = Transaction.initiate(
				"tx-uuid-5", "key-5", 10L, 20L, PaymentMethod.DEBIT_CARD, 1, 2000L);

		assertThat(tx.sameContent(10L, 20L, 2000L, PaymentMethod.DEBIT_CARD, 1)).isTrue();
		assertThat(tx.sameContent(11L, 20L, 2000L, PaymentMethod.DEBIT_CARD, 1)).isFalse();
		assertThat(tx.sameContent(10L, 21L, 2000L, PaymentMethod.DEBIT_CARD, 1)).isFalse();
		assertThat(tx.sameContent(10L, 20L, 2001L, PaymentMethod.DEBIT_CARD, 1)).isFalse();
		assertThat(tx.sameContent(10L, 20L, 2000L, PaymentMethod.PIX, 1)).isFalse();
		assertThat(tx.sameContent(10L, 20L, 2000L, PaymentMethod.CREDIT_CARD, 1)).isFalse();
		assertThat(tx.sameContent(10L, 20L, 2000L, PaymentMethod.DEBIT_CARD, 2)).isFalse();
	}
}
