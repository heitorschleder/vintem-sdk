package dev.vintem.sdk;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends one logical API call: auth, idempotency key, retries and error mapping.
 *
 * <p>Retry rules. Only retry-safe calls are retried: GETs, and POSTs sent with an
 * {@code Idempotency-Key} (the server stores their outcome under the key, so a repeat cannot
 * charge twice). Other POSTs and DELETEs are sent once. A retry-safe call is repeated, up to
 * {@code maxRetries} times, after a connection failure or timeout, a 503, or a 409
 * {@code idempotency-in-progress} (the first request with the key is still running). The wait is
 * {@code Retry-After} when the server sends it (capped at 10 s), otherwise exponential backoff
 * from 500 ms, capped at 5 s, with ±20% jitter.
 */
final class Transport {

    static final String USER_AGENT = "vintem-sdk-java/0.1.0";

    private static final long MAX_RETRY_AFTER_SECONDS = 10;
    private static final long BASE_BACKOFF_MS = 500;
    private static final long MAX_BACKOFF_MS = 5_000;
    private static final int MAX_DETAIL_CHARS = 200;

    /** A successful response; {@code idempotencyKey} is null for calls that do not send one. */
    record Response<T>(T value, boolean replayed, String idempotencyKey, int status) {
        Idempotent<T> toIdempotent() {
            return new Idempotent<>(value, replayed, idempotencyKey);
        }
    }

    private final String baseUrl;
    private final String apiKey;
    private final Duration timeout;
    private final int maxRetries;
    private final HttpClient http;
    private final Sleeper sleeper;
    private final ObjectMapper mapper;

    Transport(URI baseUrl, String apiKey, Duration timeout, int maxRetries, HttpClient http, Sleeper sleeper,
            ObjectMapper mapper) {
        this.baseUrl = baseUrl.toString().replaceAll("/+$", "");
        this.apiKey = apiKey;
        this.timeout = timeout;
        this.maxRetries = maxRetries;
        this.http = http;
        this.sleeper = sleeper;
        this.mapper = mapper;
    }

    <T> Response<T> send(String method, String path, Map<String, ?> query, Object body, Class<T> type,
            boolean idempotent, boolean auth, RequestOptions options) {
        return send(method, path, query, body, mapper.constructType(type), idempotent, auth, options);
    }

    /**
     * Sends the call, retrying per the class rules.
     *
     * @param path already encoded; use {@link #segment(String)} for path parameters
     * @param query null values are left out
     * @param body serialized as JSON, or null for no body
     * @param type the response type; {@code Void} for no body
     * @param idempotent send an {@code Idempotency-Key}, generated once for all attempts unless
     *     {@code options} carries one
     * @param auth send the API key
     * @throws VintemApiException on an error status, after the retries the status allows
     * @throws VintemConnectionException when no attempt got a response
     */
    <T> Response<T> send(String method, String path, Map<String, ?> query, Object body, JavaType type,
            boolean idempotent, boolean auth, RequestOptions options) {
        String key = !idempotent ? null
                : options.idempotencyKey() != null ? options.idempotencyKey() : UUID.randomUUID().toString();
        boolean retrySafe = method.equals("GET") || key != null;
        HttpRequest request = buildRequest(method, path, query, body, auth, key);

        for (int attempt = 1; ; attempt++) {
            boolean canRetry = retrySafe && attempt <= maxRetries;
            HttpResponse<byte[]> response;
            try {
                response = exchange(request);
            } catch (IOException e) {
                if (!canRetry) {
                    throw new VintemConnectionException(
                            method + " " + path + " failed after " + attempt + " attempt(s)", e, key);
                }
                pause(backoff(attempt), e);
                continue;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new VintemConnectionException(method + " " + path + " interrupted", e, key);
            }

            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                boolean replayed = response.headers().firstValue("Idempotent-Replayed")
                        .map("true"::equalsIgnoreCase).orElse(false);
                return new Response<>(parse(response.body(), type), replayed, key, status);
            }
            VintemApiException error = toApiException(status, response, key);
            if (!canRetry || !isRetryable(error)) {
                throw error;
            }
            pause(error.retryAfterSeconds().isPresent()
                    ? Duration.ofSeconds(Math.min(error.retryAfterSeconds().getAsLong(), MAX_RETRY_AFTER_SECONDS))
                    : backoff(attempt), error);
        }
    }

    /**
     * One attempt with a deadline on the whole exchange. {@code HttpRequest.timeout} stops at the
     * response headers, so a server that sends headers and then stalls the body would hang the
     * caller without this.
     */
    private HttpResponse<byte[]> exchange(HttpRequest request) throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<byte[]>> future =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new HttpTimeoutException("no complete response within " + timeout.toMillis() + " ms");
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            throw new IOException(e.getCause());
        }
    }

    /** GETs a {@code {"data": [...]}} list endpoint and returns the list. */
    <T> List<T> getList(String path, Map<String, ?> query, Class<T> element) {
        JavaType type = mapper.getTypeFactory().constructParametricType(ListResponse.class, element);
        ListResponse<T> response =
                this.<ListResponse<T>>send("GET", path, query, null, type, false, true, RequestOptions.none()).value();
        return response == null || response.data() == null ? List.of() : response.data();
    }

    /** Percent-encodes one path segment. */
    static String segment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private HttpRequest buildRequest(String method, String path, Map<String, ?> query, Object body, boolean auth,
            String key) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path + queryString(query)))
                .timeout(timeout)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json");
        if (auth) {
            builder.header("Authorization", "Bearer " + apiKey);
        }
        if (key != null) {
            builder.header("Idempotency-Key", key);
        }
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofByteArray(write(body)));
        }
        return builder.build();
    }

    private static String queryString(Map<String, ?> query) {
        if (query == null) {
            return "";
        }
        var joiner = new StringJoiner("&", "?", "").setEmptyValue("");
        query.forEach((name, value) -> {
            if (value != null) {
                joiner.add(segment(name) + "=" + segment(value.toString()));
            }
        });
        return joiner.toString();
    }

    private static boolean isRetryable(VintemApiException error) {
        return error.status() == 503
                || (error.status() == 409 && error.code().equals("idempotency-in-progress"));
    }

    private static Duration backoff(int attempt) {
        long base = Math.min(MAX_BACKOFF_MS, BASE_BACKOFF_MS << Math.min(attempt - 1, 20));
        double jitter = ThreadLocalRandom.current().nextDouble(0.8, 1.2);
        return Duration.ofMillis(Math.round(base * jitter));
    }

    /** Waits before the next attempt; an interrupt ends the call, reporting {@code last}. */
    private void pause(Duration delay, Exception last) {
        try {
            sleeper.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            var interrupted = new VintemConnectionException("Interrupted while waiting to retry", e);
            interrupted.addSuppressed(last);
            throw interrupted;
        }
    }

    private VintemApiException toApiException(int status, HttpResponse<byte[]> response, String key) {
        Long retryAfter = response.headers().firstValue("Retry-After").map(Transport::parseSeconds).orElse(null);
        String text = new String(response.body(), StandardCharsets.UTF_8);
        JsonNode problem = readObject(text);
        // RFC 9457: "about:blank" means the problem has no type beyond its HTTP status.
        String type = problem == null ? "" : problem.path("type").asText("");
        String code = type.isEmpty() || type.equals("about:blank") ? "" : type.substring(type.lastIndexOf('/') + 1);
        String detail = problem != null && problem.path("detail").isTextual() ? problem.path("detail").asText()
                : problem != null && problem.path("title").isTextual() ? problem.path("title").asText()
                : text.length() > MAX_DETAIL_CHARS ? text.substring(0, MAX_DETAIL_CHARS) : text;
        return new VintemApiException(status, code.isEmpty() ? "unknown" : code, detail, retryAfter, key);
    }

    private JsonNode readObject(String text) {
        try {
            JsonNode node = mapper.readTree(text);
            return node != null && node.isObject() ? node : null;
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    /** Delta-seconds form only; an HTTP-date or garbage means no hint. */
    private static Long parseSeconds(String value) {
        try {
            long seconds = Long.parseLong(value.trim());
            return seconds >= 0 ? seconds : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private <T> T parse(byte[] body, JavaType type) {
        if (body.length == 0 || type.hasRawClass(Void.class)) {
            return null;
        }
        try {
            return mapper.readValue(body, type);
        } catch (IOException e) {
            throw new UncheckedIOException("Unreadable response body for " + type, e);
        }
    }

    private byte[] write(Object body) {
        try {
            return mapper.writeValueAsBytes(body);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot serialize request body", e);
        }
    }
}
