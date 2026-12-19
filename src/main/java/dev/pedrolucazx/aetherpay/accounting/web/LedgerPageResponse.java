package dev.pedrolucazx.aetherpay.accounting.web;

import java.util.List;

import dev.pedrolucazx.aetherpay.accounting.service.LedgerPage;

/** Página do extrato exposta por {@code GET /accounts/{id}/ledger}. */
public record LedgerPageResponse(
		List<LedgerEntryResponse> items,
		int page,
		int size,
		boolean hasNext) {

	public static LedgerPageResponse from(LedgerPage page) {
		return new LedgerPageResponse(
				page.items().stream().map(LedgerEntryResponse::from).toList(),
				page.page(),
				page.size(),
				page.hasNext());
	}
}
