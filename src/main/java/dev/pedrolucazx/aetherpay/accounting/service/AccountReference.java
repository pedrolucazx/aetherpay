package dev.pedrolucazx.aetherpay.accounting.service;

public record AccountReference(long accountId, AccountKind kind, boolean active) {
}
