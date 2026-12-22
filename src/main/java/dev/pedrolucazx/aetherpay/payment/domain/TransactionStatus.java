package dev.pedrolucazx.aetherpay.payment.domain;

import java.util.EnumSet;
import java.util.Set;

public enum TransactionStatus {
	INITIATED,
	AUTHORIZED,
	CAPTURED,
	PARTIALLY_REFUNDED,
	REFUNDED,
	VOIDED,
	EXPIRED,
	REJECTED,
	DISPUTED,
	CHARGED_BACK;

	public boolean canTransitionTo(TransactionStatus next) {
		if (next == null) {
			return false;
		}
		return allowedTargets().contains(next);
	}

	private Set<TransactionStatus> allowedTargets() {
		return switch (this) {
			case INITIATED -> EnumSet.of(AUTHORIZED, CAPTURED, REJECTED, EXPIRED);
			case AUTHORIZED -> EnumSet.of(CAPTURED, VOIDED, EXPIRED);
			case CAPTURED -> EnumSet.of(PARTIALLY_REFUNDED, REFUNDED, DISPUTED);
			case PARTIALLY_REFUNDED -> EnumSet.of(PARTIALLY_REFUNDED, REFUNDED, DISPUTED);
			case DISPUTED -> EnumSet.of(CAPTURED, PARTIALLY_REFUNDED, CHARGED_BACK);
			case REJECTED, EXPIRED, VOIDED, REFUNDED, CHARGED_BACK -> EnumSet.noneOf(TransactionStatus.class);
		};
	}
}
