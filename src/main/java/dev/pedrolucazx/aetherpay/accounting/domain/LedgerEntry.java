package dev.pedrolucazx.aetherpay.accounting.domain;

import java.time.LocalDateTime;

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
