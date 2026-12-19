package dev.pedrolucazx.aetherpay.accounting.repository;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountStatus;

public record AccountRef(long id, AccountKind kind, AccountStatus status) {
}
