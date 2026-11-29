package dev.vintem.sdk;

import dev.vintem.sdk.model.DeliveryStatus;
import dev.vintem.sdk.model.WebhookDelivery;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** The webhook delivery log. */
public final class WebhookDeliveries {

    private final Transport transport;

    WebhookDeliveries(Transport transport) {
        this.transport = transport;
    }

    /**
     * Deliveries, newest first, without their attempts. Every filter may be null.
     *
     * @param limit 1 to 100, or null for the server default (20)
     */
    public List<WebhookDelivery> list(UUID endpointId, DeliveryStatus status, Integer limit) {
        if (status == DeliveryStatus.UNKNOWN) {
            throw new IllegalArgumentException("UNKNOWN is not a status the API knows");
        }
        var query = new LinkedHashMap<String, Object>();
        query.put("endpointId", endpointId);
        query.put("status", status);
        query.put("limit", limit);
        return transport.getList("/webhook-deliveries", query, WebhookDelivery.class);
    }

    /** One delivery with every attempt. */
    public WebhookDelivery get(UUID id) {
        return transport.send("GET", "/webhook-deliveries/" + id, null, null, WebhookDelivery.class, false, true,
                RequestOptions.none()).value();
    }

    /** Sends a FAILED delivery again, with a fresh budget of attempts. Not retried automatically. */
    public WebhookDelivery retry(UUID id) {
        return transport.send("POST", "/webhook-deliveries/" + id + "/retry", null, null, WebhookDelivery.class,
                false, true, RequestOptions.none()).value();
    }
}
