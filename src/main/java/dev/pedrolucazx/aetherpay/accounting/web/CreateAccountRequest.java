package dev.pedrolucazx.aetherpay.accounting.web;

import dev.pedrolucazx.aetherpay.accounting.service.AccountKind;

public record CreateAccountRequest(
		String externalId,
		String ownerExternalId,
		AccountKind kind,
		Long creditLimitCents,
		Integer statementClosingDay,
		Integer statementDueDay) {
}
