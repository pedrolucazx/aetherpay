package dev.pedrolucazx.aetherpay.accounting.service;

public record PostingResult(String postingId, boolean duplicate, java.util.List<AppliedLeg> legs) {
}
