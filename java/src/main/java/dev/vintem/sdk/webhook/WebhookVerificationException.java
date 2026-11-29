package dev.vintem.sdk.webhook;

import java.util.Locale;

/** The request is not a genuine, fresh vintem webhook; answer it with a 4xx and do not process it. */
public class WebhookVerificationException extends RuntimeException {

    public enum Reason {
        /** A {@code webhook-*} header is absent or blank. */
        MISSING_HEADER,
        /** {@code webhook-timestamp} is not Unix seconds. */
        INVALID_TIMESTAMP,
        /** {@code webhook-timestamp} is further from now than the tolerance, either way. */
        TIMESTAMP_OUT_OF_TOLERANCE,
        /** No {@code v1} signature matches the body; also the result of a re-serialized body. */
        INVALID_SIGNATURE,
        /** The configured secret is not {@code whsec_} followed by base64. */
        INVALID_SECRET;

        /** The kebab-case name shared with the TypeScript SDK, for example {@code invalid-signature}. */
        public String code() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    private final Reason reason;

    public WebhookVerificationException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
