package dev.vintem.sdk.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One event sent to one endpoint, with its retry state.
 *
 * @param payload the event body as sent
 * @param attempts only in single-delivery responses; null in lists
 */
public record WebhookDelivery(
        UUID id,
        UUID endpointId,
        UUID eventId,
        String eventType,
        JsonNode payload,
        DeliveryStatus status,
        int attemptCount,
        Instant nextAttemptAt,
        Integer lastResponseStatus,
        String lastError,
        Instant createdAt,
        Instant completedAt,
        List<DeliveryAttempt> attempts) {}
