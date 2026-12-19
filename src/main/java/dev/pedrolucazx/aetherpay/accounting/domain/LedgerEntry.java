package dev.pedrolucazx.aetherpay.accounting.domain;

import java.time.LocalDateTime;

/** Perna imutável do ledger. Sem {@code updated_at}: a linha nunca muda. */
public record LedgerEntry(
		Long id,
		String entryUuid,
		String postingId,
		String postingKey,
		Long transactionId,
		Long pixReceiptId,
		long accountId,
		EntryType entryType,
		OperationType operationType,
		long amountCents,
		long balanceAfterCents,
		String description,
		int legCount,
		LocalDateTime createdAt) {
}
