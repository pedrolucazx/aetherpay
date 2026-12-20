package dev.pedrolucazx.aetherpay.accounting.service;

import java.util.List;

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
