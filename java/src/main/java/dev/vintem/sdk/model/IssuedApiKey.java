package dev.vintem.sdk.model;

import java.time.Instant;
import java.util.UUID;

/** A new key; the API shows {@code key} only here. {@link #toString()} leaves it out. */
public record IssuedApiKey(UUID id, String label, String hint, Instant createdAt, String key) {

    @Override
    public String toString() {
        return "IssuedApiKey[id=" + id + ", label=" + label + ", hint=" + hint + ", createdAt=" + createdAt + "]";
    }
}
