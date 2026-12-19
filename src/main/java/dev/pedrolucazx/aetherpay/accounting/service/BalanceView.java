package dev.pedrolucazx.aetherpay.accounting.service;

public record BalanceView(
		long accountId,
		long availableBalanceCents,
		long creditLimitCents,
		long creditUsedCents,
		long creditReservedCents) {
}
