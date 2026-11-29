package dev.vintem.sdk.model;

/**
 * Body of {@code POST /payments/pix}.
 *
 * @param expiresInSeconds 60 to 86400, or null for the server default (1800)
 */
public record CreatePixCharge(long amountMinor, String currency, String description, Integer expiresInSeconds) {}
