package dev.pedrolucazx.aetherpay.accounting.domain;

import java.util.Set;

/**
 * Estado de saldo de uma conta. Imutável: {@link #apply} devolve o próximo estado mais o
 * {@code balanceAfterCents} da perna. Barreira de saldo depende do tipo, por isso vive aqui e não
 * num CHECK do banco (research D3).
 */
public record Balance(
		long accountId,
		long availableCents,
		long creditLimitCents,
		long creditUsedCents,
		long creditReservedCents,
		long version) {

	private static final Set<OperationType> MERCHANT_NEGATIVE_OPERATIONS = Set.of(
			OperationType.CHARGEBACK_CLAWBACK,
			OperationType.CHARGEBACK_FEE,
			OperationType.REFUND);

	public Applied apply(AccountKind kind, AccountStatus status, EntryType side, long amountCents, OperationType operation) {
		if (kind == null || status == null || side == null || operation == null) {
			throw new AccountingException(ErrorCode.INVALID_POSTING,
					"Tipo, status, sentido e operação são obrigatórios.");
		}
		if (amountCents <= 0) {
			throw new AccountingException(ErrorCode.INVALID_POSTING, "Valor da perna deve ser positivo.");
		}
		boolean debit = side == EntryType.DEBIT;
		if (debit && status != AccountStatus.ACTIVE
				&& (kind == AccountKind.CHECKING || kind == AccountKind.CREDIT_CARD)) {
			throw new AccountingException(ErrorCode.ACCOUNT_NOT_ACTIVE, "Conta não está ativa para débito.");
		}
		return switch (kind) {
			case CHECKING -> applyAvailable(debit, amountCents, true, false);
			case MERCHANT -> applyAvailable(debit, amountCents, true, MERCHANT_NEGATIVE_OPERATIONS.contains(operation));
			case SYSTEM -> applyAvailable(debit, amountCents, false, false);
			case CREDIT_CARD -> applyCredit(debit, amountCents);
		};
	}

	private Applied applyAvailable(boolean debit, long amountCents, boolean barNegativo, boolean permiteNegativo) {
		long next = debit ? subtractExact(availableCents, amountCents) : addExact(availableCents, amountCents);
		if (debit && barNegativo && next < 0 && !permiteNegativo) {
			throw new AccountingException(ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT, "Saldo insuficiente.");
		}
		return new Applied(new Balance(accountId, next, creditLimitCents, creditUsedCents, creditReservedCents, version), next);
	}

	private Applied applyCredit(boolean debit, long amountCents) {
		long used = debit ? addExact(creditUsedCents, amountCents) : subtractExact(creditUsedCents, amountCents);
		if (used < 0) {
			throw new AccountingException(ErrorCode.CREDIT_EXCEEDS_USED, "Crédito maior que o valor usado.");
		}
		if (addExact(used, creditReservedCents) > creditLimitCents) {
			throw new AccountingException(ErrorCode.INSUFFICIENT_FUNDS_OR_LIMIT, "Limite de crédito excedido.");
		}
		return new Applied(new Balance(accountId, availableCents, creditLimitCents, used, creditReservedCents, version), used);
	}

	private static long addExact(long left, long right) {
		try {
			return Math.addExact(left, right);
		} catch (ArithmeticException ex) {
			throw new AccountingException(ErrorCode.AMOUNT_OVERFLOW, "Soma de valores estourou o limite.");
		}
	}

	private static long subtractExact(long left, long right) {
		try {
			return Math.subtractExact(left, right);
		} catch (ArithmeticException ex) {
			throw new AccountingException(ErrorCode.AMOUNT_OVERFLOW, "Subtração de valores estourou o limite.");
		}
	}

	public record Applied(Balance balance, long balanceAfterCents) {
	}
}
