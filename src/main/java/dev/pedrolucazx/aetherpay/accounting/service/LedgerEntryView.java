package dev.pedrolucazx.aetherpay.accounting.service;

import java.time.LocalDateTime;

/**
 * Visão pública de uma perna do ledger (FR-017). Não expõe origem interna
 * ({@code transaction_id}/{@code pix_receipt_id}) nem o {@code BIGINT} da conta.
 * {@code balanceAfterCents}: saldo disponível após a perna; em cartão, o crédito usado.
 */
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
