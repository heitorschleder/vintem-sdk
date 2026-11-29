package dev.vintem.sdk.model;

import java.util.UUID;

/** Body of {@code POST /risk/blocked-cards}: block the card used in {@code paymentId}. */
public record BlockCard(UUID paymentId, String reason) {}
