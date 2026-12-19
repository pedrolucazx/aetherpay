package dev.pedrolucazx.aetherpay.accounting.repository;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import dev.pedrolucazx.aetherpay.accounting.domain.LedgerEntry;

@Mapper
public interface LedgerMapper {

	/** Um único INSERT multi-linha por lançamento. Sem UPDATE/DELETE: ledger append-only (FR-013). */
	int insertEntries(@Param("entries") List<LedgerEntry> entries);

	/** Pré-checagem de replay: leitura consistente SEM lock (não pega gap/supremum), ADR 034. */
	List<LedgerEntry> findEntriesByPostingKeys(@Param("keys") List<String> keys);

	/** Lê chaves que já existem (chamado só após DuplicateKeyException) com lock de registro, sem gap lock (ADR 034). */
	List<LedgerEntry> lockEntriesByPostingKeys(@Param("keys") List<String> keys);

	List<LedgerEntry> findByPostingId(@Param("postingId") String postingId);

	List<LedgerEntry> findPage(@Param("accountId") long accountId, @Param("limit") int limit, @Param("offset") long offset);
}
