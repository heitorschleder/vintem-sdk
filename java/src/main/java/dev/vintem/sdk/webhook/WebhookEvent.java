package dev.vintem.sdk.webhook;

import dev.vintem.sdk.model.Payment;
import java.time.Instant;
import java.util.UUID;

/**
 * A payment event as delivered to a webhook endpoint.
 *
 * <p>{@code type} is a plain string so that event types added to the API later reach the
 * receiver instead of failing to parse; compare it with the constants below and ignore the rest.
 *
 * @param id equals the {@code webhook-id} header and stays the same on every redelivery; dedupe on it
 * @param payment the payment as it was right after the event
 * @param refund only on {@link #PAYMENT_REFUNDED}
 */
public record WebhookEvent(UUID id, String type, Instant occurredAt, Payment payment, Refund refund) {

    public static final String PAYMENT_PENDING = "payment.pending";
    public static final String PAYMENT_AUTHORIZED = "payment.authorized";
    public static final String PAYMENT_DECLINED = "payment.declined";
    public static final String PAYMENT_CAPTURED = "payment.captured";
    public static final String PAYMENT_VOIDED = "payment.voided";
    public static final String PAYMENT_REFUNDED = "payment.refunded";

    /** The refund that caused a {@link #PAYMENT_REFUNDED} event. */
    public record Refund(UUID id, long amountMinor) {}
}
