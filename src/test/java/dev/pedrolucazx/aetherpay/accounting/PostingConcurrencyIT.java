package dev.pedrolucazx.aetherpay.accounting;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.domain.SystemCode;
import dev.pedrolucazx.aetherpay.accounting.service.EntryType;
import dev.pedrolucazx.aetherpay.accounting.service.OperationType;
import dev.pedrolucazx.aetherpay.accounting.service.PostingCommand;
import dev.pedrolucazx.aetherpay.accounting.service.PostingResult;
import dev.pedrolucazx.aetherpay.accounting.service.PostingService;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PostingConcurrencyIT extends MySqlIntegrationIT {

	private static final AtomicLong SEQ = new AtomicLong();

	@Autowired PostingService postingService;

	private static String eventId(String prefix) {
		return prefix + "-" + SEQ.incrementAndGet() + "-" + UUID.randomUUID().toString().substring(0, 8);
	}

	private static PostingCommand command(String eventId, long debitAccount, long creditAccount, long amount, OperationType operation) {
		return new PostingCommand(eventId, "concorrência", 1L, null, List.of(
				new PostingCommand.Leg("d", debitAccount, EntryType.DEBIT, amount, operation),
				new PostingCommand.Leg("c", creditAccount, EntryType.CREDIT, amount, operation)));
	}

	private long available(long accountId) {
		return balanceMapper.findByAccountId(accountId).availableCents();
	}

	/**
	 * (c) SC-004/ADR 034 achado E1: contas disjuntas e chaves novas em ledger recém-semeado.
	 * Roda primeiro (@Order(1)) para o ledger estar quase vazio, provando que não há gap lock antes do insert.
	 */
	@Test
	@Order(1)
	void contasDisjuntasComChavesNovasNaoGeramDeadlock() throws Exception {
		int threads = 4;
		int iterations = 50;
		long[] debits = new long[threads];
		long[] credits = new long[threads];
		for (int i = 0; i < threads; i++) {
			debits[i] = newAccount(AccountKind.MERCHANT);
			credits[i] = newAccount(AccountKind.MERCHANT);
		}

		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Long>> futures = new ArrayList<>();
		try {
			for (int t = 0; t < threads; t++) {
				final int thread = t;
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					long count = 0;
					for (int i = 0; i < iterations; i++) {
						PostingResult result = postingService.post(command(eventId("gap"), debits[thread], credits[thread],
								100, OperationType.CHARGEBACK_CLAWBACK));
						assertThat(result.duplicate()).isFalse();
						count++;
					}
					return count;
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			long total = 0;
			for (Future<Long> future : futures) {
				total += future.get(30, TimeUnit.SECONDS);
			}
			assertThat(total).isEqualTo((long) threads * iterations);
		} finally {
			pool.shutdownNow();
		}

		for (int i = 0; i < threads; i++) {
			assertThat(available(debits[i])).isEqualTo(-100L * iterations);
			assertThat(available(credits[i])).isEqualTo(100L * iterations);
			assertThat(ledgerMapper.findPage(debits[i], 1000, 0)).hasSize(iterations);
			assertThat(ledgerMapper.findPage(credits[i], 1000, 0)).hasSize(iterations);
		}
	}

	/** (a) SC-002: mesmo lançamento N vezes concorrentemente = 1 cópia, 1 efeito nos saldos. */
	@Test
	@Order(2)
	void mesmoLancamentoConcorrenteTemUmUnicoEfeito() throws Exception {
		long checking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long checkingBefore = available(checking);
		long clearingBefore = available(clearing);
		PostingCommand command = command(eventId("dup"), clearing, checking, 1000, OperationType.PIX_RECEIPT);

		int threads = 8;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<PostingResult>> futures = new ArrayList<>();
		try {
			for (int t = 0; t < threads; t++) {
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					return postingService.post(command);
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			List<PostingResult> results = new ArrayList<>();
			for (Future<PostingResult> future : futures) {
				results.add(future.get(30, TimeUnit.SECONDS));
			}
			assertThat(results).hasSize(threads);
			String postingId = results.get(0).postingId();
			assertThat(results).allSatisfy(r -> assertThat(r.postingId()).isEqualTo(postingId));
			assertThat(results.stream().filter(r -> !r.duplicate()).count()).isEqualTo(1);
			assertThat(results.stream().filter(PostingResult::duplicate).count()).isEqualTo(threads - 1);
			assertThat(ledgerMapper.findByPostingId(postingId)).hasSize(2);
			assertThat(available(checking)).isEqualTo(checkingBefore + 1000);
			assertThat(available(clearing)).isEqualTo(clearingBefore - 1000);
		} finally {
			pool.shutdownNow();
		}
	}

	/** (b) SC-004: contas sobrepostas em ordens opostas = 0 deadlock e 0 atualização perdida. */
	@Test
	@Order(3)
	void contasSobrepostasEmOrdensOpostasNaoGeramDeadlockNemPerdaDeAtualizacao() throws Exception {
		long accountA = newAccount(AccountKind.MERCHANT);
		long accountB = newAccount(AccountKind.MERCHANT);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		postingService.post(command(eventId("fund"), clearing, accountA, 100000, OperationType.PIX_RECEIPT));
		postingService.post(command(eventId("fund"), clearing, accountB, 100000, OperationType.PIX_RECEIPT));
		long initialA = available(accountA);
		long initialB = available(accountB);

		int threads = 4;
		int iterations = 50;
		long amountEach = 100;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Integer>> futures = new ArrayList<>();
		try {
			for (int t = 0; t < threads; t++) {
				final int thread = t;
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					int done = 0;
					for (int i = 0; i < iterations; i++) {
						boolean aToB = thread != 3;
						long debit = aToB ? accountA : accountB;
						long credit = aToB ? accountB : accountA;
						postingService.post(command(eventId("opp"), debit, credit, amountEach, OperationType.REFUND));
						done++;
					}
					return done;
				}));
			}
			assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
			start.countDown();
			for (Future<Integer> future : futures) {
				assertThat(future.get(60, TimeUnit.SECONDS)).isEqualTo(iterations);
			}
		} finally {
			pool.shutdownNow();
		}

		long ab = 3L * iterations;
		long ba = (long) iterations;
		assertThat(available(accountA)).isEqualTo(initialA - ab * amountEach + ba * amountEach);
		assertThat(available(accountB)).isEqualTo(initialB + ab * amountEach - ba * amountEach);
		assertThat(ledgerMapper.findPage(accountA, 1000, 0)).hasSize((int) (threads * iterations + 1));
		assertThat(ledgerMapper.findPage(accountB, 1000, 0)).hasSize((int) (threads * iterations + 1));
	}

	/** (d) mesmo eventId com payloads divergentes concorrentes: 1 sucesso, N-1 conflito, saldo só do vencedor. */
	@Test
	@Order(4)
	void mesmoEventIdComPayloadsDivergentesTemUmSucessoERestoConflito() throws Exception {
		long checking = newAccount(AccountKind.CHECKING);
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long checkingBefore = available(checking);
		long clearingBefore = available(clearing);
		String event = eventId("conf");
		PostingCommand payloadA = command(event, clearing, checking, 100, OperationType.PIX_RECEIPT);
		PostingCommand payloadB = new PostingCommand(event, "concorrência", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 200, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c", checking, EntryType.CREDIT, 200, OperationType.PIX_RECEIPT)));

		int threads = 6;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Object>> futures = new ArrayList<>();
		try {
			for (int t = 0; t < threads; t++) {
				final PostingCommand command = t % 2 == 0 ? payloadA : payloadB;
				futures.add(pool.submit(() -> {
					ready.countDown();
					start.await();
					try {
						return postingService.post(command);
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
			List<PostingResult> results = outcomes.stream()
					.filter(PostingResult.class::isInstance)
					.map(PostingResult.class::cast)
					.toList();
			List<PostingResult> created = results.stream().filter(result -> !result.duplicate()).toList();
			List<PostingResult> replays = results.stream().filter(PostingResult::duplicate).toList();
			assertThat(created).hasSize(1);
			// Threads com o mesmo payload do vencedor viram replay idempotente; o payload divergente conflita.
			assertThat(results).hasSize(threads / 2);
			assertThat(replays).hasSize(threads / 2 - 1);
			assertThat(results).allSatisfy(result -> {
				assertThat(result.postingId()).isEqualTo(created.get(0).postingId());
				assertThat(result.legs()).isEqualTo(created.get(0).legs());
			});
			assertThat(outcomes.stream().filter(AccountingException.class::isInstance)
					.map(AccountingException.class::cast)
					.filter(ex -> ex.code() == ErrorCode.POSTING_KEY_CONFLICT)
					.count()).isEqualTo(threads / 2);
			long winningAmount = created.get(0).legs().get(0).amountCents();
			assertThat(winningAmount).isIn(100L, 200L);
			assertThat(available(checking)).isEqualTo(checkingBefore + winningAmount);
			assertThat(available(clearing)).isEqualTo(clearingBefore - winningAmount);
			assertThat(ledgerMapper.findByPostingId(created.get(0).postingId())).hasSize(2);
			assertThat(ledgerMapper.findPage(checking, 1000, 0)).hasSize(1);
		} finally {
			pool.shutdownNow();
		}
	}
}
