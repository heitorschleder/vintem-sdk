package dev.vintem.sdk.model;

/**
 * Body of {@code POST /payments/{id}/capture}.
 *
 * @param amountMinor part of the authorized amount, or null to capture all of it
 */
public record CapturePayment(Long amountMinor) {}
