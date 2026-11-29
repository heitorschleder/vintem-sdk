package dev.vintem.sdk;

/**
 * The result of an idempotent call.
 *
 * @param value the parsed response
 * @param replayed true when the server answered with the stored result of an earlier request
 *     with the same key ({@code Idempotent-Replayed: true}) instead of performing it again
 * @param idempotencyKey the key that was sent, generated or the caller's; keep it to repeat the
 *     call safely
 */
public record Idempotent<T>(T value, boolean replayed, String idempotencyKey) {}
