package dev.pedrolucazx.aetherpay.accounting.service;

public record AccountView(
		String externalId,
		String ownerExternalId,
		AccountKind kind,
		String status,
		Long availableBalanceCents,
		Long creditLimitCents,
		Long creditUsedCents,
		Long creditReservedCents,
		Integer statementClosingDay,
		Integer statementDueDay,
		boolean created) {
}
