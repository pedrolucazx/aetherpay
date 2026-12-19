package dev.pedrolucazx.aetherpay.accounting.service;

import java.time.LocalDateTime;

public record LedgerEntryView(
		String entryUuid,
		String postingId,
		String postingKey,
		EntryType entryType,
		OperationType operationType,
		long amountCents,
		long balanceAfterCents,
		String description,
		LocalDateTime createdAt) {
}
