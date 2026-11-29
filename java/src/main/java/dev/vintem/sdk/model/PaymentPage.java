package dev.vintem.sdk.model;

import java.util.List;

/**
 * One page of payments, newest first.
 *
 * @param hasMore true when a request with {@code startingAfter} set to the last id returns more
 */
public record PaymentPage(List<Payment> data, boolean hasMore) {}
