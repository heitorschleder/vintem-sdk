package dev.vintem.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** How the payer pays. {@link #UNKNOWN} stands for a value added to the API after this SDK. */
public enum PaymentMethod {
    CARD,
    PIX,
    @JsonEnumDefaultValue
    UNKNOWN
}
