package dev.vintem.sdk.model;

import java.time.Instant;
import java.util.UUID;

/**
 * A key without its secret.
 *
 * @param hint the last characters of the key, to tell keys apart
 */
public record ApiKey(UUID id, String label, String hint, Instant createdAt, Instant lastUsedAt, Instant revokedAt) {}
