package dev.pedrolucazx.aetherpay.accounting.service;

/**
 * Visão pública de conta. Campos de saldo não aplicáveis ao tipo ficam {@code null}: disponível só
 * em contas que não são cartão; limite/usado/reservado só em {@code CREDIT_CARD}.
 */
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
