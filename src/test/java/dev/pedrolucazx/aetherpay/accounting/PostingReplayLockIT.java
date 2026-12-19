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
import dev.pedrolucazx.aetherpay.accounting.domain.SystemCode;
import dev.pedrolucazx.aetherpay.accounting.service.EntryType;
import dev.pedrolucazx.aetherpay.accounting.service.OperationType;
import dev.pedrolucazx.aetherpay.accounting.service.PostingCommand;
import dev.pedrolucazx.aetherpay.accounting.service.PostingResult;
import dev.pedrolucazx.aetherpay.accounting.service.PostingService;

/**
 * CR-1 / ADR 034: o replay classifica pelas {@code posting_key} (lock de registro) e {@code leg_count};
 * nunca lê {@code idx_ledger_posting} travando, então não segura next-key/gap lock nesse índice até o
 * commit do chamador. Limite verificado: o INSERT que falha com duplicata (INSERT-first) já deixa
 * lock X no supremum de {@code PRIMARY}/{@code entry_uuid} até o fim da transação, então um INSERT novo
 * concorrente ainda espera o chamador do replay — por isso este teste só afirma o que o fix garante.
 */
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
	void replayNaoSegraLockEmIdxLedgerPosting() throws Exception {
		long clearing = systemAccountId(SystemCode.PIX_CLEARING);
		long origin = newAccount(AccountKind.MERCHANT);
		String eventId = "replay-" + UUID.randomUUID();
		PostingResult original = postingService.post(command(eventId, clearing, origin));
		assertThat(original.duplicate()).isFalse();

		CountDownLatch replayed = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(1);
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

			// transação do replay segue aberta: nenhum lock em idx_ledger_posting
			List<String> locks = ledgerLocks();
			assertThat(locks).as("locks de ledger_entries com o replay aberto: %s", locks)
					.noneMatch(l -> l.startsWith("idx_ledger_posting|"));

			release.countDown();
			PostingResult replayResult = replay.get(10, TimeUnit.SECONDS);
			assertThat(replayResult.duplicate()).isTrue();
			assertThat(replayResult.postingId()).isEqualTo(original.postingId());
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
