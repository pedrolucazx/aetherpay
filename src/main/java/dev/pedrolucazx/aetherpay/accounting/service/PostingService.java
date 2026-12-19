package dev.pedrolucazx.aetherpay.accounting.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.Balance;
import dev.pedrolucazx.aetherpay.accounting.domain.EntryType;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.domain.LedgerEntry;
import dev.pedrolucazx.aetherpay.accounting.domain.Leg;
import dev.pedrolucazx.aetherpay.accounting.domain.OperationType;
import dev.pedrolucazx.aetherpay.accounting.domain.Posting;
import dev.pedrolucazx.aetherpay.accounting.repository.AccountMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.AccountRef;
import dev.pedrolucazx.aetherpay.accounting.repository.BalanceMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.LedgerMapper;

/**
 * Porta pública de lançamento em partidas dobradas (FR-016). Transação REQUIRED: junta-se à do
 * chamador e nunca abre I/O externo. Idempotência por {@code posting_key}: pré-checagem sem lock; chave
 * visível = classifica sem INSERT; senão INSERT-first e classifica em {@link DuplicateKeyException} —
 * nunca lê travando chave inexistente antes do INSERT (ADR 034).
 */
@Service
public class PostingService {

	private static final Logger log = LoggerFactory.getLogger(PostingService.class);

	private final AccountMapper accountMapper;
	private final BalanceMapper balanceMapper;
	private final LedgerMapper ledgerMapper;

	public PostingService(AccountMapper accountMapper, BalanceMapper balanceMapper, LedgerMapper ledgerMapper) {
		this.accountMapper = accountMapper;
		this.balanceMapper = balanceMapper;
		this.ledgerMapper = ledgerMapper;
	}

	@Transactional
	public PostingResult post(PostingCommand command) {
		Posting posting = toDomain(command);

		Set<Long> accountIdSet = new HashSet<>();
		for (Leg leg : posting.legs()) {
			accountIdSet.add(leg.accountId());
		}
		List<Long> accountIds = accountIdSet.stream().sorted().toList();

		List<AccountRef> refs = accountMapper.findKindAndStatusByIds(accountIds);
		Map<Long, AccountRef> refsById = new HashMap<>();
		for (AccountRef ref : refs) {
			refsById.put(ref.id(), ref);
		}
		if (refsById.size() != accountIds.size()) {
			throw new AccountingException(ErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente.");
		}

		List<Balance> locked = balanceMapper.lockBalancesForUpdate(accountIds);
		if (locked.size() != accountIds.size()) {
			log.error("Registro de saldo ausente para as contas {}", accountIds);
			throw new IllegalStateException("Registro de saldo ausente para as contas " + accountIds);
		}
		Map<Long, Balance> balances = new HashMap<>();
		for (Balance balance : locked) {
			balances.put(balance.accountId(), balance);
		}

		// Pré-checagem sem lock: chave visível = replay/conflito, classifica só com lock de registro e
		// nem tenta o INSERT (a duplicata deixaria X no supremum até o commit do chamador, ADR 034).
		List<String> keys = posting.legs().stream().map(posting::postingKey).toList();
		List<LedgerEntry> visible = ledgerMapper.findEntriesByPostingKeys(keys);
		if (!visible.isEmpty()) {
			// Visibilidade parcial = chave pedida que não faz parte do original (cada lançamento é
			// commitado atômico): conflito direto, sem leitura travante de chave ausente (gap lock).
			if (visible.size() != keys.size()) {
				throw conflict(null);
			}
			return resolveExisting(posting, command, null, true);
		}

		String postingId = UUID.randomUUID().toString();
		List<AppliedLeg> appliedLegs = new ArrayList<>();
		List<LedgerEntry> entries = new ArrayList<>();
		try {
			for (int i = 0; i < posting.legs().size(); i++) {
				Leg domainLeg = posting.legs().get(i);
				PostingCommand.Leg serviceLeg = command.legs().get(i);
				AccountRef ref = refsById.get(domainLeg.accountId());
				Balance current = balances.get(domainLeg.accountId());
				Balance.Applied applied = current.apply(ref.kind(), ref.status(), domainLeg.side(),
						domainLeg.amountCents(), domainLeg.operation());
				balances.put(domainLeg.accountId(), applied.balance());
				appliedLegs.add(new AppliedLeg(serviceLeg.legKey(), serviceLeg.accountId(), serviceLeg.side(),
						serviceLeg.amountCents(), applied.balanceAfterCents()));
				entries.add(new LedgerEntry(null, UUID.randomUUID().toString(), postingId,
						posting.postingKey(domainLeg), posting.transactionId(), posting.pixReceiptId(),
						domainLeg.accountId(), domainLeg.side(), domainLeg.operation(), domainLeg.amountCents(),
						applied.balanceAfterCents(), posting.description(), posting.legs().size(), null));
			}
		} catch (AccountingException ex) {
			// Repetição de um lançamento já efetivado continua idempotente mesmo se saldo/status
			// deixaram de permitir a regra de negócio depois da gravação original.
			PostingResult replay = resolveExisting(posting, command, ex, false);
			if (replay != null) {
				return replay;
			}
			throw ex;
		}

		int inserted;
		try {
			inserted = ledgerMapper.insertEntries(entries);
		} catch (DuplicateKeyException ex) {
			if (!DuplicateKeyConstraints.isOn(ex, "ledger_entries", "posting_key")) {
				log.error("DuplicateKeyException inesperada ao inserir pernas do ledger", ex);
				throw ex;
			}
			return resolveExisting(posting, command, ex, true);
		}
		if (inserted != entries.size()) {
			log.error("INSERT do ledger afetou {} linhas, esperado {}", inserted, entries.size());
			throw new IllegalStateException("Inserção do ledger afetou " + inserted + " linhas.");
		}

		for (Long accountId : accountIds) {
			int rows = balanceMapper.update(balances.get(accountId));
			if (rows != 1) {
				throw new IllegalStateException("Atualização de saldo concorrente para conta " + accountId);
			}
		}

		return new PostingResult(postingId, false, appliedLegs);
	}

	/**
	 * Confirma se as chaves pedidas correspondem exatamente ao lançamento original (mesmo
	 * {@code posting_id}, todas as pernas originais e mesmo conteúdo). {@code mustResolve=false}
	 * devolve {@code null} quando nenhuma chave existe, para o chamador relançar o erro de negócio.
	 */
	private PostingResult resolveExisting(Posting posting, PostingCommand command, Throwable cause,
			boolean mustResolve) {
		List<String> keys = posting.legs().stream().map(posting::postingKey).toList();
		List<LedgerEntry> existing = ledgerMapper.lockEntriesByPostingKeys(keys);
		if (existing.isEmpty()) {
			if (!mustResolve) {
				return null;
			}
			log.error("DuplicateKeyException em posting_key sem registro correspondente", cause);
			throw new IllegalStateException("Duplicata de posting_key sem registro correspondente.", cause);
		}
		if (existing.size() != keys.size()) {
			throw conflict(cause);
		}
		// Replay exato = todas as chaves pedidas existem, mesmo posting_id e leg_count == nº de pernas
		// pedidas (o lançamento original não tem pernas além destas). Sem leitura por posting_id:
		// idx_ledger_posting não é único e FOR SHARE nele seguraria gap lock até o commit (ADR 034).
		String originalPostingId = existing.get(0).postingId();
		if (originalPostingId == null) {
			throw conflict(cause);
		}
		Map<String, LedgerEntry> originalByKey = new HashMap<>();
		for (LedgerEntry entry : existing) {
			if (!originalPostingId.equals(entry.postingId()) || entry.legCount() != keys.size()
					|| originalByKey.put(entry.postingKey(), entry) != null) {
				throw conflict(cause);
			}
		}
		List<AppliedLeg> legs = new ArrayList<>();
		for (int i = 0; i < posting.legs().size(); i++) {
			Leg domainLeg = posting.legs().get(i);
			PostingCommand.Leg serviceLeg = command.legs().get(i);
			LedgerEntry original = originalByKey.get(posting.postingKey(domainLeg));
			if (original == null || !sameContent(domainLeg, posting, original)) {
				throw conflict(cause);
			}
			legs.add(new AppliedLeg(serviceLeg.legKey(), serviceLeg.accountId(), serviceLeg.side(),
					serviceLeg.amountCents(), original.balanceAfterCents()));
		}
		return new PostingResult(originalPostingId, true, legs);
	}

	private static boolean sameContent(Leg requested, Posting posting, LedgerEntry original) {
		return requested.accountId() == original.accountId()
				&& requested.side() == original.entryType()
				&& requested.amountCents() == original.amountCents()
				&& requested.operation() == original.operationType()
				&& Objects.equals(posting.transactionId(), original.transactionId())
				&& Objects.equals(posting.pixReceiptId(), original.pixReceiptId())
				&& Objects.equals(posting.description(), original.description());
	}

	private static AccountingException conflict(Throwable cause) {
		return new AccountingException(ErrorCode.POSTING_KEY_CONFLICT,
				"Chave de lançamento já existe com conteúdo diferente.", cause);
	}

	private static Posting toDomain(PostingCommand command) {
		if (command == null) {
			throw new AccountingException(ErrorCode.INVALID_POSTING, "Comando obrigatório.");
		}
		List<Leg> legs = null;
		if (command.legs() != null) {
			legs = new ArrayList<>();
			for (var leg : command.legs()) {
				if (leg == null || leg.side() == null || leg.operation() == null) {
					throw new AccountingException(ErrorCode.INVALID_POSTING, "Perna inválida.");
				}
				legs.add(new Leg(
						leg.legKey(),
						leg.accountId(),
						EntryType.valueOf(leg.side().name()),
						leg.amountCents(),
						OperationType.valueOf(leg.operation().name())));
			}
		}
		return new Posting(command.eventId(), command.description(), command.transactionId(),
				command.pixReceiptId(), legs);
	}
}
