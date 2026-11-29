package dev.vintem.sdk;

/**
 * Per-call options for the POSTs under {@code /payments}.
 *
 * <p>Without a key the SDK generates a UUID once per call and reuses it on every automatic
 * retry. Pass your own key (for example derived from your order id) when you may repeat the
 * call yourself later, say after a crash: the server then answers with the first result instead
 * of charging twice.
 *
 * @param idempotencyKey 1 to 255 characters, or null to let the SDK generate one
 */
public record RequestOptions(String idempotencyKey) {

    private static final RequestOptions NONE = new RequestOptions(null);

    public RequestOptions {
        if (idempotencyKey != null && (idempotencyKey.isEmpty() || idempotencyKey.length() > 255)) {
            throw new IllegalArgumentException("idempotencyKey must have 1 to 255 characters");
        }
    }

    /** No options: the SDK generates the idempotency key. */
    public static RequestOptions none() {
        return NONE;
    }

    /** Sends {@code key} as the {@code Idempotency-Key}. */
    public static RequestOptions idempotencyKey(String key) {
        if (key == null) {
            throw new IllegalArgumentException("key must not be null; use RequestOptions.none()");
        }
        return new RequestOptions(key);
    }
}
