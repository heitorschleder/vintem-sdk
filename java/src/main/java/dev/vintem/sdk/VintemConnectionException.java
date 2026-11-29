package dev.vintem.sdk;

/**
 * No usable response: the connection failed or timed out on every attempt, or the thread was
 * interrupted while waiting to retry. The cause holds the last failure.
 *
 * <p>For an idempotent call the request may still have reached the server. Repeating it with the
 * same {@link Idempotent#idempotencyKey() key} is safe; pass your own key through
 * {@link RequestOptions} if you need to know it before the call.
 */
public class VintemConnectionException extends RuntimeException {

    public VintemConnectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
