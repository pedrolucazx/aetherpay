package dev.pedrolucazx.aetherpay.accounting.service;

import java.util.List;

/** Entrada da porta pública: lançamento balanceado; usa enums espelho (Conflicts #1). */
public record PostingCommand(
		String eventId,
		String description,
		Long transactionId,
		Long pixReceiptId,
		List<Leg> legs) {

	public record Leg(
			String legKey,
			long accountId,
			EntryType side,
			long amountCents,
			OperationType operation) {
	}
}
