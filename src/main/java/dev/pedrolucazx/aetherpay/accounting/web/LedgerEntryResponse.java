package dev.pedrolucazx.aetherpay.accounting.web;

import java.time.Instant;
import java.time.ZoneOffset;

import dev.pedrolucazx.aetherpay.accounting.service.LedgerEntryView;

/** Representação HTTP de uma perna do ledger; {@code createdAt} em ISO-8601 UTC. */
public record LedgerEntryResponse(
		String entryUuid,
		String postingId,
		String postingKey,
		String entryType,
		String operationType,
		long amountCents,
		long balanceAfterCents,
		String description,
		Instant createdAt) {

	public static LedgerEntryResponse from(LedgerEntryView view) {
		return new LedgerEntryResponse(
				view.entryUuid(),
				view.postingId(),
				view.postingKey(),
				view.entryType().name(),
				view.operationType().name(),
				view.amountCents(),
				view.balanceAfterCents(),
				view.description(),
				view.createdAt().toInstant(ZoneOffset.UTC));
	}
}
