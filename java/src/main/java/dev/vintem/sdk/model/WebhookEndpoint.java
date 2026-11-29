package dev.vintem.sdk.model;

import java.time.Instant;
import java.util.UUID;

public record WebhookEndpoint(UUID id, String url, Instant createdAt) {}
