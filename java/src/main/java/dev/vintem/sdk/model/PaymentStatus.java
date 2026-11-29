package dev.vintem.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/**
 * PENDING and PAID are Pix states; AUTHORIZED, DECLINED, CAPTURED and VOIDED are card states.
 * {@link #UNKNOWN} stands for a status added to the API after this SDK, so code that switches on
 * the status keeps working and can treat it as "not handled yet".
 */
public enum PaymentStatus {
    PENDING,
    PAID,
    AUTHORIZED,
    DECLINED,
    CAPTURED,
    VOIDED,
    PARTIALLY_REFUNDED,
    REFUNDED,
    EXPIRED,
    @JsonEnumDefaultValue
    UNKNOWN
}
