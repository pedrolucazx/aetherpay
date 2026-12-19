package dev.pedrolucazx.aetherpay.accounting.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Lançamento balanceado de um mesmo evento: valida as invariantes da spec §4.0 (research D3). */
public record Posting(
		String eventId,
		String description,
		Long transactionId,
		Long pixReceiptId,
		List<Leg> legs) {

	private static final int MAX_POSTING_KEY = 160;
	private static final int MAX_DESCRIPTION = 255;
	private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9._-]+");

	public Posting {
		if (eventId == null || eventId.isBlank()) {
			throw invalid("eventId obrigatório.");
		}
		if (!KEY_ID.matcher(eventId).matches()) {
			throw invalid("eventId deve conter apenas [A-Za-z0-9._-].");
		}
		if (description == null || description.isBlank() || description.length() > MAX_DESCRIPTION) {
			throw invalid("description deve ter 1 a 255 caracteres.");
		}
		if ((transactionId == null) == (pixReceiptId == null)) {
			throw invalid("Exatamente uma origem deve ser informada.");
		}
		if (legs == null || legs.size() < 2) {
			throw invalid("Lançamento precisa de ao menos duas pernas.");
		}
		legs = List.copyOf(legs);
		Set<String> keys = new HashSet<>();
		long debitTotal = 0;
		long creditTotal = 0;
		for (Leg leg : legs) {
			if (leg == null || leg.legKey() == null || leg.legKey().isBlank()) {
				throw invalid("Perna sem legKey.");
			}
			if (!KEY_ID.matcher(leg.legKey()).matches()) {
				throw invalid("legKey deve conter apenas [A-Za-z0-9._-].");
			}
			if (leg.side() == null || leg.operation() == null) {
				throw invalid("Perna sem sentido ou operação.");
			}
			if (leg.amountCents() <= 0) {
				throw invalid("Valor da perna deve ser positivo.");
			}
			if (!keys.add(leg.legKey())) {
				throw invalid("legKey repetida no lançamento.");
			}
			if (eventId.length() + 1 + leg.legKey().length() > MAX_POSTING_KEY) {
				throw invalid("posting_key excede 160 caracteres.");
			}
			if (leg.side() == EntryType.DEBIT) {
				debitTotal = addExact(debitTotal, leg.amountCents());
			} else {
				creditTotal = addExact(creditTotal, leg.amountCents());
			}
		}
		if (debitTotal != creditTotal) {
			throw new AccountingException(ErrorCode.UNBALANCED_POSTING, "Débitos e créditos não se equilibram.");
		}
	}

	public String postingKey(Leg leg) {
		return eventId + ":" + leg.legKey();
	}

	private static long addExact(long left, long right) {
		try {
			return Math.addExact(left, right);
		} catch (ArithmeticException ex) {
			throw new AccountingException(ErrorCode.AMOUNT_OVERFLOW, "Soma de valores estourou o limite.");
		}
	}

	private static AccountingException invalid(String message) {
		return new AccountingException(ErrorCode.INVALID_POSTING, message);
	}
}
