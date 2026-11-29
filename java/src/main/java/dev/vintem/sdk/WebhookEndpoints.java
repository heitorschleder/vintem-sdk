package dev.vintem.sdk;

import dev.vintem.sdk.model.CreatedWebhookEndpoint;
import dev.vintem.sdk.model.WebhookEndpoint;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** URLs that receive payment events. These calls are not retried automatically. */
public final class WebhookEndpoints {

    private final Transport transport;

    WebhookEndpoints(Transport transport) {
        this.transport = transport;
    }

    /** Registers {@code url}. Keep the returned secret: the API never shows it again. */
    public CreatedWebhookEndpoint create(String url) {
        return transport.send("POST", "/webhook-endpoints", null, Map.of("url", url), CreatedWebhookEndpoint.class,
                false, true, RequestOptions.none()).value();
    }

    /** The enabled endpoints. */
    public List<WebhookEndpoint> list() {
        return transport.getList("/webhook-endpoints", null, WebhookEndpoint.class);
    }

    /** Disables the endpoint; its pending deliveries fail. */
    public void delete(UUID id) {
        transport.send("DELETE", "/webhook-endpoints/" + id, null, null, Void.class, false, true,
                RequestOptions.none());
    }
}
