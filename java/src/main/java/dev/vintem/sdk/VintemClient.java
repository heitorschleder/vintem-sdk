package dev.vintem.sdk;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;

/**
 * Client for the vintem payments merchant API. Thread-safe; build one and share it.
 *
 * <pre>{@code
 * VintemClient vintem = VintemClient.builder().apiKey("vk_test_...").build();
 * }</pre>
 */
public final class VintemClient {

    /** The local sandbox started by the vintem compose file. */
    public static final URI DEFAULT_BASE_URL = URI.create("http://localhost:8411");

    private final Transport transport;
    private final Payments payments;
    private final WebhookEndpoints webhookEndpoints;
    private final WebhookDeliveries webhookDeliveries;
    private final ApiKeys apiKeys;
    private final BlockedCards blockedCards;
    private final Sandbox sandbox;

    private VintemClient(Transport transport) {
        this.transport = transport;
        this.payments = new Payments(transport);
        this.webhookEndpoints = new WebhookEndpoints(transport);
        this.webhookDeliveries = new WebhookDeliveries(transport);
        this.apiKeys = new ApiKeys(transport);
        this.blockedCards = new BlockedCards(transport);
        this.sandbox = new Sandbox(transport);
    }

    public static Builder builder() {
        return new Builder();
    }

    public Payments payments() {
        return payments;
    }

    public WebhookEndpoints webhookEndpoints() {
        return webhookEndpoints;
    }

    public WebhookDeliveries webhookDeliveries() {
        return webhookDeliveries;
    }

    public ApiKeys apiKeys() {
        return apiKeys;
    }

    public BlockedCards blockedCards() {
        return blockedCards;
    }

    public Sandbox sandbox() {
        return sandbox;
    }

    Transport transport() {
        return transport;
    }

    public static final class Builder {
        private String apiKey;
        private URI baseUrl = DEFAULT_BASE_URL;
        private Duration timeout = Duration.ofSeconds(30);
        private int maxRetries = 2;
        private HttpClient httpClient;
        private Sleeper sleeper = Sleeper.THREAD;

        private Builder() {}

        /** Required: a merchant key, {@code vk_test_...}. */
        public Builder apiKey(String apiKey) {
            this.apiKey = Objects.requireNonNull(apiKey, "apiKey");
            return this;
        }

        /** Defaults to {@link #DEFAULT_BASE_URL}. */
        public Builder baseUrl(URI baseUrl) {
            this.baseUrl = Objects.requireNonNull(baseUrl, "baseUrl");
            return this;
        }

        /** Limit for each attempt, not for the whole call with its retries. Defaults to 30 s. */
        public Builder timeout(Duration timeout) {
            if (timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
            this.timeout = timeout;
            return this;
        }

        /** Retries for retry-safe calls (see {@code Transport}); 2 means up to 3 attempts. */
        public Builder maxRetries(int maxRetries) {
            if (maxRetries < 0) {
                throw new IllegalArgumentException("maxRetries must not be negative");
            }
            this.maxRetries = maxRetries;
            return this;
        }

        /** Defaults to an HTTP/1.1 client with a connect timeout equal to {@link #timeout(Duration)}. */
        public Builder httpClient(HttpClient httpClient) {
            this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
            return this;
        }

        Builder sleeper(Sleeper sleeper) {
            this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
            return this;
        }

        public VintemClient build() {
            if (apiKey == null || apiKey.isBlank()) {
                throw new IllegalStateException("apiKey is required");
            }
            HttpClient http = httpClient != null ? httpClient
                    : HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(timeout).build();
            return new VintemClient(
                    new Transport(baseUrl, apiKey, timeout, maxRetries, http, sleeper, VintemJson.newObjectMapper()));
        }
    }
}
