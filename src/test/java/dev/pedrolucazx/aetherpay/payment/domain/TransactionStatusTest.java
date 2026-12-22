package dev.pedrolucazx.aetherpay.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class TransactionStatusTest {
	private static final Map<TransactionStatus, Set<TransactionStatus>> SPEC_TRANSITIONS = Map.of(
			TransactionStatus.INITIATED, EnumSet.of(
					TransactionStatus.AUTHORIZED, TransactionStatus.CAPTURED,
					TransactionStatus.REJECTED, TransactionStatus.EXPIRED),
			TransactionStatus.AUTHORIZED, EnumSet.of(
					TransactionStatus.CAPTURED, TransactionStatus.VOIDED, TransactionStatus.EXPIRED),
			TransactionStatus.CAPTURED, EnumSet.of(
					TransactionStatus.PARTIALLY_REFUNDED, TransactionStatus.REFUNDED, TransactionStatus.DISPUTED),
			TransactionStatus.PARTIALLY_REFUNDED, EnumSet.of(
					TransactionStatus.PARTIALLY_REFUNDED, TransactionStatus.REFUNDED, TransactionStatus.DISPUTED),
			TransactionStatus.DISPUTED, EnumSet.of(
					TransactionStatus.CAPTURED, TransactionStatus.PARTIALLY_REFUNDED, TransactionStatus.CHARGED_BACK),
			TransactionStatus.REJECTED, EnumSet.noneOf(TransactionStatus.class),
			TransactionStatus.EXPIRED, EnumSet.noneOf(TransactionStatus.class),
			TransactionStatus.VOIDED, EnumSet.noneOf(TransactionStatus.class),
			TransactionStatus.REFUNDED, EnumSet.noneOf(TransactionStatus.class),
			TransactionStatus.CHARGED_BACK, EnumSet.noneOf(TransactionStatus.class));

	static Stream<Arguments> allPairs() {
		return Stream.of(TransactionStatus.values())
				.flatMap(from -> Stream.of(TransactionStatus.values())
						.map(to -> Arguments.of(from, to, SPEC_TRANSITIONS.get(from).contains(to))));
	}

	@ParameterizedTest
	@MethodSource("allPairs")
	void validaTodosOsCemParesContraTabelaDaSpec(TransactionStatus from, TransactionStatus to, boolean expected) {
		assertThat(from.canTransitionTo(to)).isEqualTo(expected);
	}

	@Test
	void cincoEstadosFinaisNaoPossuemSaida() {
		Set<TransactionStatus> finals = EnumSet.of(
				TransactionStatus.REJECTED, TransactionStatus.EXPIRED, TransactionStatus.VOIDED,
				TransactionStatus.REFUNDED, TransactionStatus.CHARGED_BACK);
		for (TransactionStatus status : finals) {
			for (TransactionStatus next : TransactionStatus.values()) {
				assertThat(status.canTransitionTo(next)).isFalse();
			}
		}
	}
}
