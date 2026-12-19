package dev.pedrolucazx.aetherpay.accounting.repository;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import dev.pedrolucazx.aetherpay.accounting.domain.LedgerEntry;

@Mapper
public interface LedgerMapper {

	/** Um único INSERT multi-linha por lançamento. Sem UPDATE/DELETE: ledger append-only (FR-013). */
	int insertEntries(@Param("entries") List<LedgerEntry> entries);

	/** Lê chaves que já existem (chamado só após DuplicateKeyException) com lock de registro (ADR 034). */
	List<LedgerEntry> lockEntriesByPostingKeys(@Param("keys") List<String> keys);

	/** Leitura corrente (FOR SHARE) de todas as pernas do lançamento original. */
	List<LedgerEntry> findEntriesByPostingIdForShare(@Param("postingId") String postingId);

	List<LedgerEntry> findByPostingId(@Param("postingId") String postingId);

	List<LedgerEntry> findPage(@Param("accountId") long accountId, @Param("limit") int limit, @Param("offset") long offset);
}
