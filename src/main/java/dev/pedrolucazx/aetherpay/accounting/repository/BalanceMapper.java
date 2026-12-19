package dev.pedrolucazx.aetherpay.accounting.repository;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import dev.pedrolucazx.aetherpay.accounting.domain.Balance;

@Mapper
public interface BalanceMapper {

	void insert(Balance balance);

	/** Trava em tabela única, na ordem da PK; recebe os ids já ordenados e deduplicados (research D4). */
	List<Balance> lockBalancesForUpdate(@Param("ids") List<Long> ids);

	Balance findByAccountId(@Param("accountId") long accountId);

	/** Leitura corrente (FOR SHARE) para o caminho de DuplicateKeyException ver o commit concorrente. */
	Balance findByAccountIdForShare(@Param("accountId") long accountId);

	/** Atualização otimista por versão; retorna as linhas afetadas (deve ser 1). */
	int update(Balance balance);
}
