package dev.vintem.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.JsonNode;
import dev.vintem.sdk.StubServer.Reply;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TransportTest {

    private static final String UUID_V4 = "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$";
    private static final String PAYMENT = "{\"id\":\"p1\",\"status\":\"AUTHORIZED\"}";

    private final List<Duration> delays = new ArrayList<>();
    private StubServer stub;

    @AfterEach
    void stop() {
        if (stub != null) {
            stub.close();
        }
    }

    private Transport transport(StubServer.Handler handler) {
        return transport(handler, Duration.ofSeconds(5), 2);
    }

    private Transport transport(StubServer.Handler handler, Duration timeout, int maxRetries) {
        stub = StubServer.start(handler);
        return VintemClient.builder()
                .apiKey("vk_test_x")
                .baseUrl(stub.url())
                .timeout(timeout)
                .maxRetries(maxRetries)
                .sleeper(delays::add)
                .build()
                .transport();
    }

    private static Transport.Response<JsonNode> post(Transport t, boolean idempotent, RequestOptions options) {
        return t.send("POST", "/payments/card", Map.of(), Map.of("amountMinor", 100), JsonNode.class,
                idempotent, true, options);
    }

    @Test
    void sendsBearerAuthAndUserAgent() {
        Transport t = transport((req, attempt) -> Reply.json(200, PAYMENT));

        t.send("GET", "/payments", Map.of(), null, JsonNode.class, false, true, RequestOptions.none());

        assertThat(stub.requests.get(0).header("authorization")).isEqualTo("Bearer vk_test_x");
        assertThat(stub.requests.get(0).header("user-agent")).startsWith("vintem-sdk-java/");
    }

    @Test
    void generatesOneIdempotencyKeyAndReusesItOnRetryAfterADroppedConnection() {
        Transport t = transport((req, attempt) -> attempt == 1
                ? Reply.DROP
                : Reply.json(201, PAYMENT).withHeader("Idempotent-Replayed", "true"));

        var result = post(t, true, RequestOptions.none());

        assertThat(result.replayed()).isTrue();
        assertThat(result.status()).isEqualTo(201);
        assertThat(result.value().get("id").asText()).isEqualTo("p1");
        assertThat(stub.requests).hasSize(2);
        String first = stub.requests.get(0).header("idempotency-key");
        assertThat(first).matches(UUID_V4);
        assertThat(stub.requests.get(1).header("idempotency-key")).isEqualTo(first);
        assertThat(result.idempotencyKey()).isEqualTo(first);
    }

    @Test
    void usesTheCallersIdempotencyKey() {
        Transport t = transport((req, attempt) -> Reply.json(201, PAYMENT));

        var result = post(t, true, RequestOptions.idempotencyKey("order-1001-pay"));

        assertThat(stub.requests.get(0).header("idempotency-key")).isEqualTo("order-1001-pay");
        assertThat(result.idempotencyKey()).isEqualTo("order-1001-pay");
        assertThat(result.replayed()).isFalse();
    }

    @Test
    void retries503HonoringRetryAfterThenThrowsLedgerUnavailable() {
        Transport t = transport((req, attempt) ->
                Reply.problem(503, "ledger-unavailable").withHeader("Retry-After", "2"));

        var error = catchThrowableOfType(VintemApiException.class, () -> post(t, true, RequestOptions.none()));

        assertThat(error.status()).isEqualTo(503);
        assertThat(error.code()).isEqualTo("ledger-unavailable");
        assertThat(error.retryAfterSeconds()).hasValue(2);
        assertThat(delays).containsExactly(Duration.ofSeconds(2), Duration.ofSeconds(2));
        assertThat(stub.requests).hasSize(3);
        assertThat(stub.requests).extracting(r -> r.header("idempotency-key")).containsOnly(
                stub.requests.get(0).header("idempotency-key"));
    }

    @Test
    void retries409IdempotencyInProgress() {
        Transport t = transport((req, attempt) -> attempt == 1
                ? Reply.problem(409, "idempotency-in-progress")
                : Reply.json(201, PAYMENT));

        var result = post(t, true, RequestOptions.none());

        assertThat(result.status()).isEqualTo(201);
        assertThat(stub.requests).hasSize(2);
    }

    @Test
    void doesNotRetry409IdempotencyConflict() {
        Transport t = transport((req, attempt) -> Reply.problem(409, "idempotency-conflict"));

        var error = catchThrowableOfType(VintemApiException.class, () -> post(t, true, RequestOptions.none()));

        assertThat(error.code()).isEqualTo("idempotency-conflict");
        assertThat(error.status()).isEqualTo(409);
        assertThat(stub.requests).hasSize(1);
    }

    @Test
    void doesNotRetryNonIdempotentPostOrDeleteOn503() {
        Transport t = transport((req, attempt) -> Reply.problem(503, "ledger-unavailable"));

        assertThatThrownBy(() -> post(t, false, RequestOptions.none())).isInstanceOf(VintemApiException.class);
        assertThat(stub.requests).hasSize(1);
        assertThat(stub.requests.get(0).header("idempotency-key")).isNull();

        assertThatThrownBy(() -> t.send("DELETE", "/webhook-endpoints/x", Map.of(), null, Void.class, false, true,
                RequestOptions.none())).isInstanceOf(VintemApiException.class);
        assertThat(stub.requests).hasSize(2);
        assertThat(delays).isEmpty();
    }

    @Test
    void mapsNonJson502ToCodeUnknown() {
        Transport t = transport((req, attempt) ->
                new Reply(502, Map.of("Content-Type", "text/html"), "<html>Bad gateway</html>"));

        var error = catchThrowableOfType(VintemApiException.class, () -> post(t, true, RequestOptions.none()));

        assertThat(error.status()).isEqualTo(502);
        assertThat(error.code()).isEqualTo("unknown");
        assertThat(error.detail()).isEqualTo("<html>Bad gateway</html>");
        assertThat(error.retryAfterSeconds()).isEmpty();
    }

    @Test
    void throwsVintemConnectionExceptionAfterRetriesAreExhausted() {
        Transport t = transport((req, attempt) -> Reply.DROP);

        assertThatThrownBy(() -> post(t, true, RequestOptions.none()))
                .isInstanceOf(VintemConnectionException.class)
                .hasCauseInstanceOf(java.io.IOException.class);
        assertThat(stub.requests).hasSize(3);
    }

    @Test
    void timeoutAbortsAnAttempt() {
        Transport t = transport((req, attempt) -> Reply.HANG, Duration.ofMillis(50), 0);

        assertThatThrownBy(() -> t.send("GET", "/payments", Map.of(), null, JsonNode.class, false, true,
                RequestOptions.none()))
                .isInstanceOf(VintemConnectionException.class)
                .hasCauseInstanceOf(HttpTimeoutException.class);
        assertThat(stub.requests).hasSize(1);
    }

    @Test
    void backoffWithoutRetryAfterGrows() {
        Transport t = transport((req, attempt) -> Reply.problem(503, "ledger-unavailable"));

        assertThatThrownBy(() -> post(t, true, RequestOptions.none())).isInstanceOf(VintemApiException.class);

        assertThat(delays).hasSize(2);
        assertThat(delays.get(0).toMillis()).isBetween(400L, 600L);
        assertThat(delays.get(1).toMillis()).isBetween(800L, 1200L);
    }

    @Test
    void carriesTheGeneratedIdempotencyKeyOnTheErrorWhen503RetriesRunOut() {
        Transport t = transport((req, attempt) -> Reply.problem(503, "ledger-unavailable"));

        var error = catchThrowableOfType(VintemApiException.class, () -> post(t, true, RequestOptions.none()));

        assertThat(error.idempotencyKey()).hasValue(stub.requests.get(0).header("idempotency-key"));
        assertThat(error.idempotencyKey().orElseThrow()).matches(UUID_V4);
    }

    @Test
    void carriesTheGeneratedIdempotencyKeyOnTheConnectionExceptionWhenEveryAttemptDrops() {
        Transport t = transport((req, attempt) -> Reply.DROP);

        var error = catchThrowableOfType(VintemConnectionException.class, () -> post(t, true, RequestOptions.none()));

        assertThat(error.idempotencyKey()).hasValue(stub.requests.get(0).header("idempotency-key"));
    }

    @Test
    void mapsAnAboutBlankProblemToCodeUnknown() {
        Transport t = transport((req, attempt) -> Reply.json(405,
                "{\"type\":\"about:blank\",\"title\":\"Method Not Allowed\",\"status\":405}"));

        var error = catchThrowableOfType(VintemApiException.class, () -> t.send("GET", "/payments", Map.of(), null,
                JsonNode.class, false, true, RequestOptions.none()));

        assertThat(error.code()).isEqualTo("unknown");
        assertThat(error.detail()).isEqualTo("Method Not Allowed");
    }

    @Test
    void keepsTheBodyAsDetailForJsonErrorsThatAreNotProblems() {
        String body = "{\"timestamp\":\"2026-11-29T00:00:00Z\",\"status\":500,\"error\":\"Internal Server Error\"}";
        Transport t = transport((req, attempt) -> Reply.json(500, body));

        var error = catchThrowableOfType(VintemApiException.class, () -> t.send("GET", "/payments", Map.of(), null,
                JsonNode.class, false, true, RequestOptions.none()));

        assertThat(error.code()).isEqualTo("unknown");
        assertThat(error.detail()).isEqualTo(body);
    }

    @Test
    void timeoutCoversABodyThatStalls() {
        Transport t = transport((req, attempt) -> Reply.STALL_BODY, Duration.ofMillis(200), 0);

        long started = System.nanoTime();
        assertThatThrownBy(() -> t.send("GET", "/payments", Map.of(), null, JsonNode.class, false, true,
                RequestOptions.none()))
                .isInstanceOf(VintemConnectionException.class)
                .hasCauseInstanceOf(HttpTimeoutException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
    }
}
