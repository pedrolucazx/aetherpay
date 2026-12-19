package dev.pedrolucazx.aetherpay.accounting.service;

/** Entrada de abertura de conta; usa o enum espelho de {@code AccountKind} (Contracts #1). */
public record CreateAccountCommand(
		String externalId,
		String ownerExternalId,
		AccountKind kind,
		Long creditLimitCents,
		Integer statementClosingDay,
		Integer statementDueDay) {
}
