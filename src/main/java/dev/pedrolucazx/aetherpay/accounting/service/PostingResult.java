package dev.pedrolucazx.aetherpay.accounting.service;

/** Saída da porta pública: {@code duplicate = true} devolve os dados do original, sem novo efeito. */
public record PostingResult(String postingId, boolean duplicate, java.util.List<AppliedLeg> legs) {
}
