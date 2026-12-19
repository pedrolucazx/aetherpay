package dev.pedrolucazx.aetherpay.accounting.repository;

import dev.pedrolucazx.aetherpay.accounting.domain.AccountKind;
import dev.pedrolucazx.aetherpay.accounting.domain.AccountStatus;

/** Projeção mínima de conta (id/tipo/status) para aplicar pernas sem travar {@code accounts}. */
public record AccountRef(long id, AccountKind kind, AccountStatus status) {
}
