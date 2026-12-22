package dev.pedrolucazx.aetherpay.payment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import dev.pedrolucazx.aetherpay.accounting.service.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.service.AccountReference;
import dev.pedrolucazx.aetherpay.accounting.service.AccountService;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentErrorCode;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentException;
import dev.pedrolucazx.aetherpay.payment.domain.PaymentMethod;
import dev.pedrolucazx.aetherpay.payment.domain.Transaction;
import dev.pedrolucazx.aetherpay.payment.repository.TransactionMapper;

/** Corrida na mesma chave: a busca prévia não acha nada e o INSERT bate no UNIQUE. */
class PaymentServiceTest {
	private static final PayCommand COMMAND =
			new PayCommand("key-1", "buyer", "merchant", 2000L, PaymentMethod.DEBIT_CARD, 1);
	private static final DuplicateKeyException DUPLICATE = new DuplicateKeyException("duplicada");

	private final AccountService accountService = mock(AccountService.class);
	private final DebitCaptureService debitCaptureService = mock(DebitCaptureService.class);
	private final TransactionMapper transactionMapper = mock(TransactionMapper.class);
	private final PaymentService paymentService =
			new PaymentService(accountService, debitCaptureService, transactionMapper);

	@BeforeEach
	void perdeACorrida() {
		when(accountService.findReference("buyer"))
				.thenReturn(Optional.of(new AccountReference(10L, AccountKind.CHECKING, true)));
		when(accountService.findReference("merchant"))
				.thenReturn(Optional.of(new AccountReference(20L, AccountKind.MERCHANT, true)));
		when(debitCaptureService.execute(any(), anyLong(), anyBoolean(), anyLong(), anyBoolean(), anyLong()))
				.thenThrow(DUPLICATE);
	}

	@Test
	void mesmoConteudoDevolveATransacaoVencedora() {
		Transaction winner = captured(10L);
		when(transactionMapper.findByIdempotencyKey("key-1")).thenReturn(null, winner);

		assertThat(paymentService.pay(COMMAND)).isSameAs(winner);
	}

	@Test
	void conteudoDiferenteGeraConflito() {
		when(transactionMapper.findByIdempotencyKey("key-1")).thenReturn(null, captured(99L));

		assertThatThrownBy(() -> paymentService.pay(COMMAND))
				.isInstanceOfSatisfying(PaymentException.class,
						ex -> assertThat(ex.code()).isEqualTo(PaymentErrorCode.IDEMPOTENCY_KEY_CONFLICT));
	}

	@Test
	void chaveNaoEncontradaRelancaAExcecaoOriginal() {
		when(transactionMapper.findByIdempotencyKey("key-1")).thenReturn(null, (Transaction) null);

		assertThatThrownBy(() -> paymentService.pay(COMMAND)).isSameAs(DUPLICATE);
	}

	private static Transaction captured(long buyerId) {
		return Transaction.initiate("uuid-1", "key-1", buyerId, 20L, PaymentMethod.DEBIT_CARD, 1, 2000L)
				.capture(LocalDateTime.of(2026, 12, 22, 12, 0));
	}
}
