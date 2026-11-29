package dev.vintem.sdk.model;

import java.time.Instant;
import java.util.UUID;

/**
 * A card payment or Pix charge. Amounts are integer minor units of {@code currency} (centavos
 * for BRL).
 *
 * @param declineReason set when {@code status} is DECLINED, for example {@code insufficient_funds}
 * @param risk null for Pix charges
 * @param card null for Pix charges
 * @param pix null for card payments
 */
public record Payment(
        UUID id,
        PaymentMethod method,
        PaymentStatus status,
        UUID merchantId,
        long amountMinor,
        String currency,
        long capturedMinor,
        long refundedMinor,
        String description,
        String declineReason,
        RiskAssessment risk,
        CardSummary card,
        PixDetails pix,
        Instant createdAt,
        Instant updatedAt) {}
