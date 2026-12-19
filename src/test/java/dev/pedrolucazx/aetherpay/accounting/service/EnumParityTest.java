package dev.pedrolucazx.aetherpay.accounting.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

/** Conflicts #1 / ADR 034: enums espelho em {@code service/} idênticos em constantes e ordem aos de {@code domain/}. */
class EnumParityTest {

	private static String[] names(Enum<?>[] values) {
		return Arrays.stream(values).map(Enum::name).toArray(String[]::new);
	}

	@Test
	void accountKindEspelhado() {
		assertThat(names(AccountKind.values()))
				.isEqualTo(names(dev.pedrolucazx.aetherpay.accounting.domain.AccountKind.values()));
	}

	@Test
	void systemCodeEspelhado() {
		assertThat(names(SystemCode.values()))
				.isEqualTo(names(dev.pedrolucazx.aetherpay.accounting.domain.SystemCode.values()));
	}

	@Test
	void entryTypeEspelhado() {
		assertThat(names(EntryType.values()))
				.isEqualTo(names(dev.pedrolucazx.aetherpay.accounting.domain.EntryType.values()));
	}

	@Test
	void operationTypeEspelhado() {
		assertThat(names(OperationType.values()))
				.isEqualTo(names(dev.pedrolucazx.aetherpay.accounting.domain.OperationType.values()));
	}
}
