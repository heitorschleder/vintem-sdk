package dev.vintem.sdk.model;

/** Body of {@code POST /payments/{id}/refunds}. */
public record RefundPayment(long amountMinor) {}
