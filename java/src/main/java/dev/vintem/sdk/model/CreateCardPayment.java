package dev.vintem.sdk.model;

/** Body of {@code POST /payments/card}. */
public record CreateCardPayment(long amountMinor, String currency, String description, CardDetails card) {}
