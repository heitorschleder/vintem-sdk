package dev.vintem.sdk.webhook;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.vintem.sdk.VintemJson;
import dev.vintem.sdk.webhook.WebhookVerificationException.Reason;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Verifies webhook requests signed the way vintem signs them (Standard Webhooks).
 *
 * <p>The signature covers {@code <webhook-id>.<webhook-timestamp>.<raw body>}, byte for byte, so
 * pass the body exactly as received ({@code @RequestBody String} or {@code byte[]} in Spring), never
 * an object your framework parsed and wrote back: a different key order, spacing or a dropped
 * {@code null} fails verification.
 */
public final class Webhooks {

    /** How far {@code webhook-timestamp} may be from now, in either direction, by default. */
    public static final Duration DEFAULT_TOLERANCE = Duration.ofMinutes(5);

    private static final String SECRET_PREFIX = "whsec_";
    private static final ObjectMapper MAPPER = VintemJson.newObjectMapper();

    private Webhooks() {}

    /** Verifies against the system clock with {@link #DEFAULT_TOLERANCE}. */
    public static WebhookEvent verify(String secret, Map<String, String> headers, String rawBody) {
        return verify(secret, headers, rawBody, Instant.now(), DEFAULT_TOLERANCE);
    }

    public static WebhookEvent verify(String secret, Map<String, String> headers, String rawBody, Instant now,
            Duration tolerance) {
        return verify(secret, headers, rawBody.getBytes(StandardCharsets.UTF_8), now, tolerance);
    }

    /** Verifies against the system clock with {@link #DEFAULT_TOLERANCE}. */
    public static WebhookEvent verify(String secret, Map<String, String> headers, byte[] rawBody) {
        return verify(secret, headers, rawBody, Instant.now(), DEFAULT_TOLERANCE);
    }

    /**
     * Checks the signature and the timestamp, then parses the body.
     *
     * @param headers the request headers; names are matched case-insensitively
     * @param rawBody the body exactly as received
     * @throws WebhookVerificationException when the request must be rejected
     */
    public static WebhookEvent verify(String secret, Map<String, String> headers, byte[] rawBody, Instant now,
            Duration tolerance) {
        byte[] key = decodeSecret(secret);
        var byName = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        byName.putAll(headers);
        String id = required(byName, "webhook-id");
        String timestamp = required(byName, "webhook-timestamp");
        String signatures = required(byName, "webhook-signature");

        long seconds;
        try {
            seconds = Long.parseLong(timestamp);
        } catch (NumberFormatException e) {
            throw new WebhookVerificationException(Reason.INVALID_TIMESTAMP, "webhook-timestamp is not Unix seconds");
        }
        if (Math.abs(now.getEpochSecond() - seconds) > tolerance.toSeconds()) {
            throw new WebhookVerificationException(Reason.TIMESTAMP_OUT_OF_TOLERANCE,
                    "webhook-timestamp is more than " + tolerance.toSeconds() + " s from now");
        }

        byte[] expected = hmac(key, id, timestamp, rawBody);
        if (!anyMatches(signatures, expected)) {
            throw new WebhookVerificationException(Reason.INVALID_SIGNATURE, "No v1 signature matches the body");
        }
        try {
            return MAPPER.readValue(rawBody, WebhookEvent.class);
        } catch (IOException e) {
            throw new IllegalArgumentException("The signed body is not a payment event", e);
        }
    }

    /**
     * Signs a body as vintem would, for testing your receiver.
     *
     * @return the {@code webhook-signature} header value, {@code v1,<base64>}
     */
    public static String sign(String secret, String id, long timestamp, String body) {
        byte[] mac = hmac(decodeSecret(secret), id, Long.toString(timestamp), body.getBytes(StandardCharsets.UTF_8));
        return "v1," + Base64.getEncoder().encodeToString(mac);
    }

    private static String required(Map<String, String> headers, String name) {
        String value = headers.get(name);
        if (value == null || value.isBlank()) {
            throw new WebhookVerificationException(Reason.MISSING_HEADER, "Missing " + name + " header");
        }
        return value.trim();
    }

    private static byte[] decodeSecret(String secret) {
        if (secret == null || !secret.startsWith(SECRET_PREFIX)) {
            throw new WebhookVerificationException(Reason.INVALID_SECRET, "The secret must start with whsec_");
        }
        try {
            byte[] key = Base64.getDecoder().decode(secret.substring(SECRET_PREFIX.length()));
            if (key.length == 0) {
                throw new IllegalArgumentException("empty");
            }
            return key;
        } catch (IllegalArgumentException e) {
            throw new WebhookVerificationException(Reason.INVALID_SECRET, "The secret is not whsec_ + base64");
        }
    }

    private static byte[] hmac(byte[] key, String id, String timestamp, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update((id + "." + timestamp + ".").getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(body);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available", e);
        }
    }

    /** The header may list several signatures (key rotation); any matching {@code v1} one is enough. */
    private static boolean anyMatches(String header, byte[] expected) {
        boolean matched = false;
        for (String entry : header.trim().split(" +")) {
            int comma = entry.indexOf(',');
            if (comma < 0 || !entry.substring(0, comma).equals("v1")) {
                continue;
            }
            byte[] candidate;
            try {
                candidate = Base64.getDecoder().decode(entry.substring(comma + 1));
            } catch (IllegalArgumentException e) {
                continue;
            }
            matched |= MessageDigest.isEqual(expected, candidate);
        }
        return matched;
    }
}
