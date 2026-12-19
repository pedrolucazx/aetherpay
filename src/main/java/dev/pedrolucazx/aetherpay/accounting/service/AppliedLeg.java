package dev.pedrolucazx.aetherpay.accounting.service;

/** Perna efetivamente aplicada, com o saldo resultante da conta após a perna. */
public record AppliedLeg(
		String legKey,
		long accountId,
		EntryType side,
		long amountCents,
		long balanceAfterCents) {
}
