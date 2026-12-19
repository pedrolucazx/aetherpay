package dev.pedrolucazx.aetherpay.accounting.service;

/** Saldo de uma conta em centavos inteiros. */
public record BalanceView(
		long accountId,
		long availableBalanceCents,
		long creditLimitCents,
		long creditUsedCents,
		long creditReservedCents) {
}
