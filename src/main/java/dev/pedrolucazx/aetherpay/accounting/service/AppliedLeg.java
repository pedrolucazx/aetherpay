package dev.pedrolucazx.aetherpay.accounting.service;

public record AppliedLeg(
		String legKey,
		long accountId,
		EntryType side,
		long amountCents,
		long balanceAfterCents) {
}
