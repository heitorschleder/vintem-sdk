package dev.vintem.sdk.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.vintem.sdk.VintemJson;
import dev.vintem.sdk.model.PaymentStatus;
import dev.vintem.sdk.webhook.WebhookVerificationException.Reason;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class WebhooksTest {

    private static final Duration TOLERANCE = Duration.ofMinutes(5);
    private static final List<JsonNode> VECTORS = loadVectors();
    private static final JsonNode VALID = VECTORS.stream()
            .filter(v -> v.path("name").asText().equals("valid")).findFirst().orElseThrow();

    private static List<JsonNode> loadVectors() {
        Path file = Path.of(System.getProperty("vintem.repoRoot", "..")).resolve("fixtures/webhook-vectors.json");
        try {
            var vectors = new ArrayList<JsonNode>();
            new ObjectMapper().readTree(file.toFile()).path("vectors").forEach(vectors::add);
            return vectors;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + file.toAbsolutePath(), e);
        }
    }

    static Stream<JsonNode> vectors() {
        return VECTORS.stream();
    }

    private static Map<String, String> headers(JsonNode v) {
        return Map.of(
                "webhook-id", v.path("id").asText(),
                "webhook-timestamp", v.path("timestamp").asText(),
                "webhook-signature", v.path("signature").asText());
    }

    private static Instant now(JsonNode v) {
        return Instant.ofEpochSecond(v.path("now").asLong());
    }

    private static String secret(JsonNode v) {
        return v.path("secret").asText();
    }

    private static String body(JsonNode v) {
        return v.path("body").asText();
    }

    private static Reason failure(Runnable verification) {
        return catchThrowableOfType(WebhookVerificationException.class, verification::run).reason();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("vectors")
    void sharedVectors(JsonNode v) {
        if (v.path("valid").asBoolean()) {
            WebhookEvent event = Webhooks.verify(secret(v), headers(v), body(v), now(v), TOLERANCE);
            assertThat(event.id()).isEqualTo(UUID.fromString(v.path("id").asText()));
        } else {
            Reason reason = failure(() -> Webhooks.verify(secret(v), headers(v), body(v), now(v), TOLERANCE));
            assertThat(reason.code()).isEqualTo(v.path("reason").asText());
        }
    }

    @Test
    void validVectorParsesTheEvent() {
        WebhookEvent event = Webhooks.verify(secret(VALID), headers(VALID), body(VALID), now(VALID), TOLERANCE);

        assertThat(event.type()).isEqualTo(WebhookEvent.PAYMENT_CAPTURED);
        assertThat(event.occurredAt()).isEqualTo(Instant.parse("2025-11-29T07:06:40Z"));
        assertThat(event.payment().status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(event.payment().amountMinor()).isEqualTo(12000L);
        assertThat(event.refund()).isNull();
    }

    @Test
    void missingWebhookSignatureHeaderIsMissingHeader() {
        var headers = Map.of("webhook-id", VALID.path("id").asText(),
                "webhook-timestamp", VALID.path("timestamp").asText());

        assertThat(failure(() -> Webhooks.verify(secret(VALID), headers, body(VALID), now(VALID), TOLERANCE)))
                .isEqualTo(Reason.MISSING_HEADER);
    }

    @Test
    void headerNamesAreCaseInsensitive() {
        var headers = Map.of(
                "Webhook-Id", VALID.path("id").asText(),
                "WEBHOOK-TIMESTAMP", VALID.path("timestamp").asText(),
                "Webhook-Signature", VALID.path("signature").asText());

        assertThat(Webhooks.verify(secret(VALID), headers, body(VALID), now(VALID), TOLERANCE)).isNotNull();
    }

    @Test
    void secretWithoutWhsecPrefixIsInvalidSecret() {
        String bare = secret(VALID).substring("whsec_".length());

        assertThat(failure(() -> Webhooks.verify(bare, headers(VALID), body(VALID), now(VALID), TOLERANCE)))
                .isEqualTo(Reason.INVALID_SECRET);
        assertThat(failure(() -> Webhooks.verify("whsec_not base64!", headers(VALID), body(VALID), now(VALID),
                TOLERANCE))).isEqualTo(Reason.INVALID_SECRET);
    }

    @Test
    void byteArrayBodyVerifiesLikeTheString() {
        byte[] raw = body(VALID).getBytes(StandardCharsets.UTF_8);

        WebhookEvent event = Webhooks.verify(secret(VALID), headers(VALID), raw, now(VALID), TOLERANCE);

        assertThat(event).isEqualTo(Webhooks.verify(secret(VALID), headers(VALID), body(VALID), now(VALID), TOLERANCE));
    }

    @Test
    void bodyReserializedByAFrameworkFails() throws Exception {
        // What a controller that binds @RequestBody WebhookEvent and writes it back would hand over.
        ObjectMapper mapper = VintemJson.newObjectMapper();
        String reserialized = mapper.writeValueAsString(mapper.readValue(body(VALID), WebhookEvent.class));
        assertThat(reserialized).isNotEqualTo(body(VALID));

        assertThat(failure(() -> Webhooks.verify(secret(VALID), headers(VALID), reserialized, now(VALID), TOLERANCE)))
                .isEqualTo(Reason.INVALID_SIGNATURE);
    }

    @Test
    void signOutputVerifies() {
        String id = UUID.randomUUID().toString();
        long timestamp = 1_764_400_000L;
        String body = """
                {"id":"%s","type":"payment.refunded","occurredAt":"2026-11-29T10:00:00Z",\
                "payment":{"id":"%s","status":"PARTIALLY_REFUNDED","amountMinor":12000},\
                "refund":{"id":"%s","amountMinor":2000}}""".formatted(id, UUID.randomUUID(), UUID.randomUUID());

        String signature = Webhooks.sign(secret(VALID), id, timestamp, body);

        assertThat(signature).startsWith("v1,");
        var headers = Map.of("webhook-id", id, "webhook-timestamp", Long.toString(timestamp),
                "webhook-signature", signature);
        WebhookEvent event = Webhooks.verify(secret(VALID), headers, body, Instant.ofEpochSecond(timestamp), TOLERANCE);
        assertThat(event.type()).isEqualTo(WebhookEvent.PAYMENT_REFUNDED);
        assertThat(event.refund().amountMinor()).isEqualTo(2000L);
    }

    @Test
    void signMatchesTheSharedVector() {
        String signature = Webhooks.sign(secret(VALID), VALID.path("id").asText(),
                VALID.path("timestamp").asLong(), body(VALID));

        assertThat(signature).isEqualTo(VALID.path("signature").asText());
    }

    @Test
    void unknownEventTypeStaysAString() {
        String id = UUID.randomUUID().toString();
        String body = "{\"id\":\"" + id + "\",\"type\":\"payment.disputed\",\"occurredAt\":\"2026-11-29T10:00:00Z\","
                + "\"payment\":{\"status\":\"CHARGEBACK\"},\"newField\":true}";
        var headers = Map.of("webhook-id", id, "webhook-timestamp", "1764400000",
                "webhook-signature", Webhooks.sign(secret(VALID), id, 1_764_400_000L, body));

        WebhookEvent event = Webhooks.verify(secret(VALID), headers, body, Instant.ofEpochSecond(1_764_400_000L),
                TOLERANCE);

        assertThat(event.type()).isEqualTo("payment.disputed");
        assertThat(event.payment().status()).isEqualTo(PaymentStatus.UNKNOWN);
    }

    @Test
    void defaultOverloadUsesTheClockAndRejectsAnOldTimestamp() {
        assertThat(failure(() -> Webhooks.verify(secret(VALID), headers(VALID), body(VALID))))
                .isEqualTo(Reason.TIMESTAMP_OUT_OF_TOLERANCE);
    }
}
