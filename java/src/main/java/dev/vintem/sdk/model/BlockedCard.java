package dev.vintem.sdk.model;

import java.time.Instant;
import java.util.UUID;

public record BlockedCard(UUID id, String cardLast4, String reason, Instant createdAt) {}
