package dev.vintem.sdk;

import java.util.Optional;
import java.util.OptionalLong;

/**
 * The API answered with an error status.
 *
 * <p>{@link #code()} is the last path segment of the problem {@code type}, for example
 * {@code invalid-state} for {@code https://vintem.dev/problems/invalid-state}; it is
 * {@code unknown} when the body has no type or is not JSON (an HTML page from a proxy, for
 * example), in which case {@link #detail()} holds the start of the body.
 */
public class VintemApiException extends RuntimeException {

    private final int status;
    private final String code;
    private final String detail;
    private final Long retryAfterSeconds;
    private final String idempotencyKey;

    public VintemApiException(int status, String code, String detail, Long retryAfterSeconds) {
        this(status, code, detail, retryAfterSeconds, null);
    }

    public VintemApiException(int status, String code, String detail, Long retryAfterSeconds, String idempotencyKey) {
        super("HTTP " + status + " " + code + (detail == null || detail.isEmpty() ? "" : ": " + detail));
        this.status = status;
        this.code = code;
        this.detail = detail == null ? "" : detail;
        this.retryAfterSeconds = retryAfterSeconds;
        this.idempotencyKey = idempotencyKey;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public String detail() {
        return detail;
    }

    /** The {@code Retry-After} header in seconds, when the server sent one. */
    public OptionalLong retryAfterSeconds() {
        return retryAfterSeconds == null ? OptionalLong.empty() : OptionalLong.of(retryAfterSeconds);
    }

    /**
     * The {@code Idempotency-Key} the request carried, also when the SDK generated it. After a
     * {@code 503 ledger-unavailable} the server finishes the operation when the same key comes back.
     */
    public Optional<String> idempotencyKey() {
        return Optional.ofNullable(idempotencyKey);
    }
}
