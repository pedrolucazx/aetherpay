package dev.pedrolucazx.aetherpay.accounting.web;

import dev.pedrolucazx.aetherpay.accounting.service.AccountView;

/** Representação HTTP de uma conta; valores em centavos inteiros, campos inaplicáveis ao tipo nulos. */
public record AccountResponse(
		String externalId,
		String ownerExternalId,
		String kind,
		String status,
		Long availableBalanceCents,
		Long creditLimitCents,
		Long creditUsedCents,
		Long creditReservedCents,
		Integer statementClosingDay,
		Integer statementDueDay) {

	public static AccountResponse from(AccountView view) {
		return new AccountResponse(
				view.externalId(),
				view.ownerExternalId(),
				view.kind().name(),
				view.status(),
				view.availableBalanceCents(),
				view.creditLimitCents(),
				view.creditUsedCents(),
				view.creditReservedCents(),
				view.statementClosingDay(),
				view.statementDueDay());
	}
}
