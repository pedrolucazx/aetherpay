package dev.pedrolucazx.aetherpay.payment.repository;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import dev.pedrolucazx.aetherpay.payment.domain.Transaction;

@Mapper
public interface TransactionMapper {
	int insert(Transaction transaction);

	Transaction findByIdempotencyKey(@Param("idempotencyKey") String idempotencyKey);
}
