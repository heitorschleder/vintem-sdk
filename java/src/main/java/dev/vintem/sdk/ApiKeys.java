package dev.vintem.sdk;

import dev.vintem.sdk.model.ApiKey;
import dev.vintem.sdk.model.IssuedApiKey;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The merchant's API keys. These calls are not retried automatically. */
public final class ApiKeys {

    private final Transport transport;

    ApiKeys(Transport transport) {
        this.transport = transport;
    }

    /** Issues a key. Keep the returned key: the API never shows it again. */
    public IssuedApiKey create(String label) {
        return transport.send("POST", "/api-keys", null, Map.of("label", label), IssuedApiKey.class, false, true,
                RequestOptions.none()).value();
    }

    /** Every key, revoked ones included, without secrets. */
    public List<ApiKey> list() {
        return transport.getList("/api-keys", null, ApiKey.class);
    }

    /** Revokes a key; revoking a revoked key does nothing. The last active key cannot be revoked. */
    public void revoke(UUID id) {
        transport.send("DELETE", "/api-keys/" + id, null, null, Void.class, false, true, RequestOptions.none());
    }
}
