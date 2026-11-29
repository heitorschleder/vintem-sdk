package dev.vintem.sdk.model;

import java.time.Instant;
import java.util.UUID;

/**
 * A new endpoint with its signing secret ({@code whsec_...}), which the API shows only here.
 * {@link #toString()} leaves the secret out.
 */
public record CreatedWebhookEndpoint(UUID id, String url, String secret, Instant createdAt) {

    @Override
    public String toString() {
        return "CreatedWebhookEndpoint[id=" + id + ", url=" + url + ", createdAt=" + createdAt + "]";
    }
}
