package dev.pedrolucazx.aetherpay.accounting.web;

import dev.pedrolucazx.aetherpay.accounting.service.AccountKind;

/** Corpo de {@code POST /accounts}. Campos de cartão são opcionais aqui e validados pelo domínio. */
public record CreateAccountRequest(
		String externalId,
		String ownerExternalId,
		AccountKind kind,
		Long creditLimitCents,
		Integer statementClosingDay,
		Integer statementDueDay) {
}
