package dev.pedrolucazx.aetherpay.accounting.service;

import java.util.List;

/** Página do extrato de conta; {@code hasNext} é derivado de {@code size+1} linhas, sem {@code COUNT}. */
public record LedgerPage(List<LedgerEntryView> items, int page, int size, boolean hasNext) {
}
