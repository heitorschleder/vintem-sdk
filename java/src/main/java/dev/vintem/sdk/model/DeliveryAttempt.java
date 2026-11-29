package dev.vintem.sdk.model;

import java.time.Instant;

/**
 * @param responseStatus null when no response came back; {@code error} says why
 */
public record DeliveryAttempt(Instant attemptedAt, Integer responseStatus, String error, long durationMs) {}
