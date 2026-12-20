package dev.pedrolucazx.aetherpay.accounting;

import static org.assertj.core.api.Assertions.assertThat;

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

import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.domain.SystemCode;
import dev.pedrolucazx.aetherpay.accounting.service.EntryType;
import dev.pedrolucazx.aetherpay.accounting.service.OperationType;
import dev.pedrolucazx.aetherpay.accounting.service.PostingCommand;
import dev.pedrolucazx.aetherpay.accounting.service.PostingResult;
import dev.pedrolucazx.aetherpay.accounting.service.PostingService;

class PostingReplayLockIT extends MySqlIntegrationIT {
	@Autowired PostingService postingService;
	@Autowired DataSource dataSource;
	@Autowired TransactionTemplate transactionTemplate;

	private static PostingCommand command(String eventId, long debit, long credit) {
		return new PostingCommand(eventId, "replay lock", 1L, null, List.of(
				new PostingCommand.Leg("d", debit, EntryType.DEBIT, 100, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c", credit, EntryType.CREDIT, 100, OperationType.PIX_RECEIPT)));
	}

	@Test
	void replayAbertoSoTemLockDeRegistroENaoBloqueiaLancamentoNovo() throws Exception {
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long origin = newAccount(AccountKind.MERCHANT);
		String eventId = "replay-" + UUID.randomUUID();
		PostingResult original = postingService.post(command(eventId, clearing, origin));
		assertThat(original.duplicate()).isFalse();

		CountDownLatch replayed = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<PostingResult> replay = pool.submit(() -> transactionTemplate.execute(status -> {
				PostingResult result = postingService.post(command(eventId, clearing, origin));
				replayed.countDown();
				try {
					release.await(20, TimeUnit.SECONDS);
				} catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				return result;
			}));
			assertThat(replayed.await(20, TimeUnit.SECONDS)).isTrue();

			List<String> locks = ledgerLocks();
			System.out.println("DATA_LOCKS ledger_entries com replay aberto: " + locks);
			assertThat(locks).as("locks de ledger_entries com o replay aberto: %s", locks)
					.isNotEmpty()
					.allMatch(l -> l.contains("REC_NOT_GAP"));

			long otherDebit = systemAccountId(SystemCode.FEE_REVENUE);
			long otherCredit = newAccount(AccountKind.MERCHANT);
			Future<PostingResult> fresh = pool.submit(() -> postingService.post(
					command("fresh-" + UUID.randomUUID(), otherDebit, otherCredit)));
			assertThat(fresh.get(3, TimeUnit.SECONDS).duplicate()).isFalse();

			release.countDown();
			PostingResult replayResult = replay.get(10, TimeUnit.SECONDS);
			assertThat(replayResult.duplicate()).isTrue();
			assertThat(replayResult.postingId()).isEqualTo(original.postingId());
		} finally {
			release.countDown();
			pool.shutdownNow();
		}
	}

	@Test
	void replayComPernaExtraFalhaSemGapLock() throws Exception {
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long origin = newAccount(AccountKind.MERCHANT);
		long extra = newAccount(AccountKind.MERCHANT);
		String eventId = "partial-" + UUID.randomUUID();
		postingService.post(command(eventId, clearing, origin));

		PostingCommand threeLegs = new PostingCommand(eventId, "replay lock", 1L, null, List.of(
				new PostingCommand.Leg("d", clearing, EntryType.DEBIT, 100, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("c", origin, EntryType.CREDIT, 60, OperationType.PIX_RECEIPT),
				new PostingCommand.Leg("e", extra, EntryType.CREDIT, 40, OperationType.PIX_RECEIPT)));

		CountDownLatch failed = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(1);
		java.util.concurrent.atomic.AtomicReference<ErrorCode> code = new java.util.concurrent.atomic.AtomicReference<>();
		try {
			Future<?> caller = pool.submit(() -> {
				try {
					transactionTemplate.execute(status -> {
						try {
							postingService.post(threeLegs);
						} catch (AccountingException ex) {
							code.set(ex.code());
						}
						failed.countDown();
						try {
							release.await(20, TimeUnit.SECONDS);
						} catch (InterruptedException ex) {
							Thread.currentThread().interrupt();
						}
						return null;
					});
				} catch (org.springframework.transaction.UnexpectedRollbackException expected) {
				}
			});
			assertThat(failed.await(20, TimeUnit.SECONDS)).isTrue();

			List<String> locks = ledgerLocks();
			System.out.println("DATA_LOCKS visibilidade parcial: " + locks);
			assertThat(code.get()).isEqualTo(ErrorCode.POSTING_KEY_CONFLICT);
			assertThat(locks).as("locks de ledger_entries com a tx aberta: %s", locks)
					.noneMatch(l -> l.contains("supremum")
							|| (l.contains("GAP") && !l.contains("REC_NOT_GAP")));

			release.countDown();
			caller.get(10, TimeUnit.SECONDS);
		} finally {
			release.countDown();
			pool.shutdownNow();
		}
	}

	private List<String> ledgerLocks() throws Exception {
		List<String> rows = new ArrayList<>();
		try (Connection connection = dataSource.getConnection();
				PreparedStatement ps = connection.prepareStatement(
						"SELECT INDEX_NAME, CONCAT(LOCK_MODE, ' ', IFNULL(LOCK_DATA, '')) FROM performance_schema.data_locks "
								+ "WHERE OBJECT_SCHEMA = DATABASE() AND OBJECT_NAME = 'ledger_entries' "
								+ "AND LOCK_TYPE = 'RECORD'");
				ResultSet rs = ps.executeQuery()) {
			while (rs.next()) {
				rows.add(rs.getString(1) + "|" + rs.getString(2));
			}
		}
		return rows;
	}
}
