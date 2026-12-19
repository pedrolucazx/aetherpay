package dev.pedrolucazx.aetherpay.accounting.service;

import java.util.List;
import java.util.Objects;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.pedrolucazx.aetherpay.accounting.domain.Account;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountingException;
import dev.pedrolucazx.aetherpay.accounting.domain.Balance;
import dev.pedrolucazx.aetherpay.accounting.domain.ErrorCode;
import dev.pedrolucazx.aetherpay.accounting.domain.LedgerEntry;
import dev.pedrolucazx.aetherpay.accounting.repository.AccountMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.BalanceMapper;
import dev.pedrolucazx.aetherpay.accounting.repository.LedgerMapper;

/**
 * Porta pública de contas (FR-016). Abertura idempotente por {@code external_id} UNIQUE (ADR 032):
 * INSERT primeiro; mesma carga devolve a existente, carga divergente é conflito. Sem I/O externo.
 */
@Service
public class AccountService {

	private static final int MAX_PAGE = 10_000;
	private static final int MAX_SIZE = 200;

	private final AccountMapper accountMapper;
	private final BalanceMapper balanceMapper;
	private final LedgerMapper ledgerMapper;

	public AccountService(AccountMapper accountMapper, BalanceMapper balanceMapper, LedgerMapper ledgerMapper) {
		this.accountMapper = accountMapper;
		this.balanceMapper = balanceMapper;
		this.ledgerMapper = ledgerMapper;
	}

	@Transactional
	public AccountView create(CreateAccountCommand command) {
		if (command == null) {
			throw new AccountingException(ErrorCode.VALIDATION_ERROR, "Comando obrigatório.");
		}
		dev.pedrolucazx.aetherpay.accounting.domain.AccountKind domainKind = command.kind() == null
				? null
				: dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.valueOf(command.kind().name());
		Account account = Account.open(command.externalId(), command.ownerExternalId(), domainKind,
				command.creditLimitCents(), command.statementClosingDay(), command.statementDueDay());

		try {
			accountMapper.insert(account);
		} catch (DuplicateKeyException ex) {
			// Leitura corrente: um chamador com snapshot REPEATABLE READ antigo não veria o commit
			// concorrente numa leitura consistente (research D9).
			Account existing = accountMapper.findByExternalIdForShare(command.externalId());
			if (existing == null) {
				throw new AccountingException(ErrorCode.EXTERNAL_ID_CONFLICT,
						"Não foi possível confirmar a conta existente para este externalId.");
			}
			Balance existingBalance = balanceMapper.findByAccountIdForShare(existing.id());
			if (!samePayload(existing, existingBalance, command, domainKind)) {
				throw new AccountingException(ErrorCode.EXTERNAL_ID_CONFLICT,
						"Já existe conta com este externalId e dados diferentes.");
			}
			return toView(existing, existingBalance, false);
		}

		Account saved = accountMapper.findByExternalId(command.externalId());
		long creditLimit = domainKind == dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.CREDIT_CARD
				? command.creditLimitCents()
				: 0L;
		balanceMapper.insert(new Balance(saved.id(), 0L, creditLimit, 0L, 0L, 0L));
		return toView(saved, new Balance(saved.id(), 0L, creditLimit, 0L, 0L, 0L), true);
	}

	@Transactional(readOnly = true)
	public long systemAccountId(SystemCode code) {
		if (code == null) {
			throw new AccountingException(ErrorCode.VALIDATION_ERROR, "Código de conta de sistema obrigatório.");
		}
		Long id = accountMapper.findSystemAccountId(
				dev.pedrolucazx.aetherpay.accounting.domain.SystemCode.valueOf(code.name()));
		if (id == null) {
			throw new AccountingException(ErrorCode.ACCOUNT_NOT_FOUND, "Conta de sistema inexistente.");
		}
		return id;
	}

	@Transactional(readOnly = true)
	public BalanceView balance(long accountId) {
		Balance balance = balanceMapper.findByAccountId(accountId);
		if (balance == null) {
			throw new AccountingException(ErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente.");
		}
		return new BalanceView(balance.accountId(), balance.availableCents(), balance.creditLimitCents(),
				balance.creditUsedCents(), balance.creditReservedCents());
	}

	@Transactional(readOnly = true)
	public AccountView get(String externalId) {
		if (externalId == null || externalId.isBlank()) {
			throw new AccountingException(ErrorCode.VALIDATION_ERROR, "externalId obrigatório.");
		}
		Account account = accountMapper.findByExternalId(externalId);
		if (account == null) {
			throw new AccountingException(ErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente.");
		}
		Balance balance = balanceMapper.findByAccountId(account.id());
		if (balance == null) {
			throw new AccountingException(ErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente.");
		}
		return toView(account, balance, false);
	}

	@Transactional(readOnly = true)
	public LedgerPage ledger(String externalId, int page, int size) {
		if (page < 0 || page > MAX_PAGE) {
			throw new AccountingException(ErrorCode.VALIDATION_ERROR,
					"page deve estar entre 0 e " + MAX_PAGE + ".");
		}
		if (size < 1 || size > MAX_SIZE) {
			throw new AccountingException(ErrorCode.VALIDATION_ERROR,
					"size deve estar entre 1 e " + MAX_SIZE + ".");
		}
		if (externalId == null || externalId.isBlank()) {
			throw new AccountingException(ErrorCode.VALIDATION_ERROR, "externalId obrigatório.");
		}
		Account account = accountMapper.findByExternalId(externalId);
		if (account == null) {
			throw new AccountingException(ErrorCode.ACCOUNT_NOT_FOUND, "Conta inexistente.");
		}
		List<LedgerEntry> rows = ledgerMapper.findPage(account.id(), size + 1, (long) page * size);
		boolean hasNext = rows.size() > size;
		List<LedgerEntryView> items = rows.stream()
				.limit(size)
				.map(AccountService::toEntryView)
				.toList();
		return new LedgerPage(items, page, size, hasNext);
	}

	private static LedgerEntryView toEntryView(LedgerEntry entry) {
		return new LedgerEntryView(
				entry.entryUuid(),
				entry.postingId(),
				entry.postingKey(),
				EntryType.valueOf(entry.entryType().name()),
				OperationType.valueOf(entry.operationType().name()),
				entry.amountCents(),
				entry.balanceAfterCents(),
				entry.description(),
				entry.createdAt());
	}

	private static boolean samePayload(Account existing, Balance balance, CreateAccountCommand command,
			dev.pedrolucazx.aetherpay.accounting.domain.AccountKind domainKind) {
		if (existing.kind() != domainKind || balance == null) {
			return false;
		}
		boolean expectedLimit = domainKind == dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.CREDIT_CARD
				? balance.creditLimitCents() == command.creditLimitCents()
				: balance.creditLimitCents() == 0L;
		return expectedLimit
				&& Objects.equals(existing.ownerExternalId(), command.ownerExternalId())
				&& Objects.equals(existing.statementClosingDay(), command.statementClosingDay())
				&& Objects.equals(existing.statementDueDay(), command.statementDueDay());
	}

	private static AccountView toView(Account account, Balance balance, boolean created) {
		Long available = null;
		Long creditLimit = null;
		Long creditUsed = null;
		Long creditReserved = null;
		if (account.kind() == dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.CREDIT_CARD) {
			creditLimit = balance.creditLimitCents();
			creditUsed = balance.creditUsedCents();
			creditReserved = balance.creditReservedCents();
		} else {
			available = balance.availableCents();
		}
		return new AccountView(account.externalId(), account.ownerExternalId(),
				AccountKind.valueOf(account.kind().name()), account.status().name(),
				available, creditLimit, creditUsed, creditReserved,
				account.statementClosingDay(), account.statementDueDay(), created);
	}
}
