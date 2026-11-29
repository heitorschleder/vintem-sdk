package dev.vintem.sdk;

import java.util.Optional;

/**
 * No usable response: the connection failed or timed out on every attempt, or the thread was
 * interrupted while waiting to retry. The cause holds the last failure.
 *
 * <p>For an idempotent call the request may still have reached the server. Repeating it with the
 * same {@link #idempotencyKey() key} is safe and returns the original result instead of repeating it.
 */
public class VintemConnectionException extends RuntimeException {

    private final String idempotencyKey;

    public VintemConnectionException(String message, Throwable cause) {
        this(message, cause, null);
    }

    public VintemConnectionException(String message, Throwable cause, String idempotencyKey) {
        super(message, cause);
        this.idempotencyKey = idempotencyKey;
    }

    /** The {@code Idempotency-Key} the request carried, also when the SDK generated it. */
    public Optional<String> idempotencyKey() {
        return Optional.ofNullable(idempotencyKey);
    }
}
