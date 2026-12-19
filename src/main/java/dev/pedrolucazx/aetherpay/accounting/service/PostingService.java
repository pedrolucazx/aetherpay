package dev.pedrolucazx.aetherpay.accounting.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.Balance;
import dev.pedrolucazx.aetherpay.accounting.domain.EntryType;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.domain.LedgerEntry;
import dev.pedrolucazx.aetherpay.accounting.domain.OperationType;
import dev.pedrolucazx.aetherpay.accounting.domain.Posting;
import dev.pedrolucazx.aetherpay.accounting.repository.AccountMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.AccountRef;
import dev.pedrolucazx.aetherpay.accounting.repository.BalanceMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.LedgerMapper;

/**
 * Porta pública de lançamento em partidas dobradas (FR-016). Transação REQUIRED: junta-se à do
 * chamador e nunca abre I/O externo. Idempotência por {@code posting_key}: INSERT primeiro e só
 * classifica em {@link DuplicateKeyException} — nunca lê travando chave inexistente (ADR 034).
 */
@Service
public class PostingService {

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
		for (var leg : command.legs()) {
			accountIdSet.add(leg.accountId());
		}
		List<Long> accountIds = accountIdSet.stream().sorted().toList();

		List<Balance> locked = balanceMapper.lockBalancesForUpdate(accountIds);
		if (locked.size() != accountIds.size()) {
			throw new AccountingException(ErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente.");
		}
		Map<Long, Balance> balances = new HashMap<>();
		for (Balance balance : locked) {
			balances.put(balance.accountId(), balance);
		}

		List<AccountRef> refs = accountMapper.findKindAndStatusByIds(accountIds);
		Map<Long, AccountRef> refsById = new HashMap<>();
		for (AccountRef ref : refs) {
			refsById.put(ref.id(), ref);
		}
		if (refsById.size() != accountIds.size()) {
			throw new AccountingException(ErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente.");
		}

		String postingId = UUID.randomUUID().toString();
		List<AppliedLeg> appliedLegs = new ArrayList<>();
		List<LedgerEntry> entries = new ArrayList<>();
		for (int i = 0; i < posting.legs().size(); i++) {
			var domainLeg = posting.legs().get(i);
			var serviceLeg = command.legs().get(i);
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
					applied.balanceAfterCents(), posting.description(), null));
		}

		try {
			ledgerMapper.insertEntries(entries);
		} catch (DuplicateKeyException ex) {
			return handleDuplicate(ex, entries, command, appliedLegs);
		}

		for (Long accountId : accountIds) {
			int rows = balanceMapper.update(balances.get(accountId));
			if (rows != 1) {
				throw new IllegalStateException("Atualização de saldo concorrente para conta " + accountId);
			}
		}

		return new PostingResult(postingId, false, appliedLegs);
	}

	private PostingResult handleDuplicate(DuplicateKeyException ex, List<LedgerEntry> entries,
			PostingCommand command, List<AppliedLeg> requestedLegs) {
		List<String> keys = entries.stream().map(LedgerEntry::postingKey).toList();
		List<LedgerEntry> existing = ledgerMapper.lockEntriesByPostingKeys(keys);
		if (existing.size() != entries.size()) {
			throw conflict();
		}
		String originalPostingId = existing.get(0).postingId();
		Map<String, LedgerEntry> byKey = new LinkedHashMap<>();
		for (LedgerEntry entry : existing) {
			if (!originalPostingId.equals(entry.postingId())) {
				throw conflict();
			}
			byKey.put(entry.postingKey(), entry);
		}
		List<AppliedLeg> legs = new ArrayList<>();
		for (int i = 0; i < entries.size(); i++) {
			LedgerEntry requested = entries.get(i);
			LedgerEntry original = byKey.get(requested.postingKey());
			if (original == null || !sameContent(requested, original)) {
				throw conflict();
			}
			AppliedLeg leg = requestedLegs.get(i);
			legs.add(new AppliedLeg(leg.legKey(), leg.accountId(), leg.side(), leg.amountCents(),
					original.balanceAfterCents()));
		}
		return new PostingResult(originalPostingId, true, legs);
	}

	private static boolean sameContent(LedgerEntry requested, LedgerEntry original) {
		return requested.accountId() == original.accountId()
				&& requested.entryType() == original.entryType()
				&& requested.amountCents() == original.amountCents()
				&& requested.operationType() == original.operationType()
				&& java.util.Objects.equals(requested.transactionId(), original.transactionId())
				&& java.util.Objects.equals(requested.pixReceiptId(), original.pixReceiptId())
				&& java.util.Objects.equals(requested.description(), original.description());
	}

	private static AccountingException conflict() {
		return new AccountingException(ErrorCode.POSTING_KEY_CONFLICT,
				"Chave de lançamento já existe com conteúdo diferente.");
	}

	private static Posting toDomain(PostingCommand command) {
		if (command == null) {
			throw new AccountingException(ErrorCode.INVALID_POSTING, "Comando obrigatório.");
		}
		List<dev.pedrolucazx.aetherpay.accounting.domain.Leg> legs = null;
		if (command.legs() != null) {
			legs = new ArrayList<>();
			for (var leg : command.legs()) {
				if (leg == null || leg.side() == null || leg.operation() == null) {
					throw new AccountingException(ErrorCode.INVALID_POSTING, "Perna inválida.");
				}
				legs.add(new dev.pedrolucazx.aetherpay.accounting.domain.Leg(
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
