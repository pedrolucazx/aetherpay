package dev.pedrolucazx.aetherpay.accounting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class PostingTest {

	private static Leg leg(String key, long accountId, EntryType side, long amount, OperationType op) {
		return new Leg(key, accountId, side, amount, op);
	}

	private static Posting posting(List<Leg> legs) {
		return new Posting("evt-1", "captura", 10L, null, legs);
	}

	@Test
	void postingValidoPassaEChavePorPerna() {
		var p = posting(List.of(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE)));
		assertThat(p.postingKey(p.legs().get(0))).isEqualTo("evt-1:d");
		assertThat(p.postingKey(p.legs().get(1))).isEqualTo("evt-1:c");
	}

	@Test
	void menosDeDuasPernasRejeitado() {
		assertThatThrownBy(() -> posting(List.of(leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}

	@Test
	void valorNaoPositivoRejeitado() {
		assertThatThrownBy(() -> posting(List.of(
				leg("d", 1, EntryType.DEBIT, 0, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 0, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}

	@Test
	void legKeyRepetidaRejeitada() {
		assertThatThrownBy(() -> posting(List.of(
				leg("x", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("x", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}

	@Test
	void legKeyComDoisPontosRejeitada() {
		assertThatThrownBy(() -> posting(List.of(
				leg("a:b", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}

	@Test
	void eventIdOuLegKeyComEspacoOuDoisPontosRejeitados() {
		assertThatThrownBy(() -> new Posting("evt:1", "x", 1L, null, List.of(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
		assertThatThrownBy(() -> new Posting("evt 1", "x", 1L, null, List.of(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
		assertThatThrownBy(() -> posting(List.of(
				leg("d ", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}

	@Test
	void sentidoOuOperacaoNulosRejeitadosComInvalidPosting() {
		assertThatThrownBy(() -> posting(List.of(
				leg("d", 1, null, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
		assertThatThrownBy(() -> posting(List.of(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, null))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}

	@Test
	void origemAusenteOuDuplaRejeitada() {
		assertThatThrownBy(() -> new Posting("evt-1", "x", null, null, List.of(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
		assertThatThrownBy(() -> new Posting("evt-1", "x", 1L, 2L, List.of(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}

	@Test
	void camposVaziosRejeitados() {
		assertThatThrownBy(() -> new Posting(" ", "x", 1L, null, List.of(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
		assertThatThrownBy(() -> new Posting("evt-1", "", 1L, null, List.of(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}

	@Test
	void postingKeyMaiorQue160Rejeitada() {
		var eventId = "e".repeat(155);
		assertThatThrownBy(() -> new Posting(eventId, "x", 1L, null, List.of(
				leg("legkey", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("legke2", 2, EntryType.CREDIT, 100, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}

	@Test
	void desbalanceadoRejeitado() {
		assertThatThrownBy(() -> posting(List.of(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, 99, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.UNBALANCED_POSTING));
	}

	@Test
	void somaEstourandoViraAmountOverflow() {
		assertThatThrownBy(() -> posting(List.of(
				leg("d", 1, EntryType.DEBIT, Long.MAX_VALUE, OperationType.PURCHASE_CAPTURE),
				leg("c", 2, EntryType.CREDIT, Long.MAX_VALUE, OperationType.PURCHASE_CAPTURE),
				leg("d2", 3, EntryType.DEBIT, Long.MAX_VALUE, OperationType.PURCHASE_CAPTURE),
				leg("c2", 4, EntryType.CREDIT, Long.MAX_VALUE, OperationType.PURCHASE_CAPTURE))))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.AMOUNT_OVERFLOW));
	}

	@Test
	void pernaNulaRejeitadaComInvalidPostingSemNullPointer() {
		assertThatThrownBy(() -> posting(Arrays.asList(
				leg("d", 1, EntryType.DEBIT, 100, OperationType.PURCHASE_CAPTURE),
				null)))
				.isInstanceOfSatisfying(AccountingException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.INVALID_POSTING));
	}
}
