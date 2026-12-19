package dev.pedrolucazx.aetherpay.accounting.repository;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import dev.pedrolucazx.aetherpay.accounting.domain.Account;
import dev.pedrolucazx.aetherpay.accounting.domain.SystemCode;

@Mapper
public interface AccountMapper {

	void insert(Account account);

	Account findByExternalId(@Param("externalId") String externalId);

	/** Leitura corrente (FOR SHARE) para o caminho de DuplicateKeyException ver o commit concorrente. */
	Account findByExternalIdForShare(@Param("externalId") String externalId);

	Account findById(@Param("id") long id);

	List<AccountRef> findKindAndStatusByIds(@Param("ids") List<Long> ids);

	Long findSystemAccountId(@Param("systemCode") SystemCode systemCode);
}
