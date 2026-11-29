package dev.vintem.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** State of a webhook delivery. {@link #UNKNOWN} stands for a value added after this SDK. */
public enum DeliveryStatus {
    PENDING,
    SUCCEEDED,
    FAILED,
    @JsonEnumDefaultValue
    UNKNOWN
}
