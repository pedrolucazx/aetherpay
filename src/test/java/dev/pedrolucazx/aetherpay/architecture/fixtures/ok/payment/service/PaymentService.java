package dev.pedrolucazx.aetherpay.architecture.fixtures.ok.payment.service;

import dev.pedrolucazx.aetherpay.architecture.fixtures.ok.settlement.service.payment.PaymentLink;

/** service de um modulo pode usar o service publico de outro (A3 nao bloqueia). */
public class PaymentService {
	PaymentLink paymentLink;
}
