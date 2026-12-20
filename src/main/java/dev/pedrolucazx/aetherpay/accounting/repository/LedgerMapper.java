package dev.pedrolucazx.aetherpay.accounting.repository;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import dev.pedrolucazx.aetherpay.accounting.domain.LedgerEntry;

@Mapper
public interface LedgerMapper {
	int insertEntries(@Param("entries") List<LedgerEntry> entries);

	List<LedgerEntry> findEntriesByPostingKeys(@Param("keys") List<String> keys);

	List<LedgerEntry> lockEntriesByPostingKeys(@Param("keys") List<String> keys);

	List<LedgerEntry> findByPostingId(@Param("postingId") String postingId);

	List<LedgerEntry> findPage(@Param("accountId") long accountId, @Param("limit") int limit, @Param("offset") long offset);
}
