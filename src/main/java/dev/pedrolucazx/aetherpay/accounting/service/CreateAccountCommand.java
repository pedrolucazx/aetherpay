package dev.pedrolucazx.aetherpay.accounting.service;

public record CreateAccountCommand(
		String externalId,
		String ownerExternalId,
		AccountKind kind,
		Long creditLimitCents,
		Integer statementClosingDay,
		Integer statementDueDay) {
}
