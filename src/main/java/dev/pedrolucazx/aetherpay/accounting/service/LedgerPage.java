package dev.pedrolucazx.aetherpay.accounting.service;

import java.util.List;

public record LedgerPage(List<LedgerEntryView> items, int page, int size, boolean hasNext) {
}
