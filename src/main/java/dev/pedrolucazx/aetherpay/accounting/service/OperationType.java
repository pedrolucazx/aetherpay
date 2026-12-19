package dev.pedrolucazx.aetherpay.accounting.service;

/** Espelho de contrato de {@link dev.pedrolucazx.aetherpay.accounting.domain.OperationType} (Conflicts #1). */
public enum OperationType {
	PURCHASE_CAPTURE,
	PIX_RECEIPT,
	PIX_RETURN,
	SETTLEMENT_PAYOUT,
	FEE_DEDUCTION,
	REFUND,
	CHARGEBACK_CLAWBACK,
	CHARGEBACK_FEE,
	SETTLEMENT_ADJUSTMENT
}
