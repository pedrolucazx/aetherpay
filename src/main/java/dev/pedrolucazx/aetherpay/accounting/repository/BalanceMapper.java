package dev.pedrolucazx.aetherpay.accounting.repository;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import dev.pedrolucazx.aetherpay.accounting.domain.Balance;

@Mapper
public interface BalanceMapper {
	int insert(Balance balance);

	List<Balance> lockBalancesForUpdate(@Param("ids") List<Long> ids);

	Balance findByAccountId(@Param("accountId") long accountId);

	Balance findByAccountIdForShare(@Param("accountId") long accountId);

	int update(Balance balance);
}
