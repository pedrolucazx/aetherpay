package dev.pedrolucazx.aetherpay.accounting.domain;

public record Leg(
		String legKey,
		long accountId,
		EntryType side,
		long amountCents,
		OperationType operation) {
}
