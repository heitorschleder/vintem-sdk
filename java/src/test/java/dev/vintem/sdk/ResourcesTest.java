package dev.vintem.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.vintem.sdk.StubServer.Reply;
import dev.vintem.sdk.model.BlockedCard;
import dev.vintem.sdk.model.CapturePayment;
import dev.vintem.sdk.model.CardDetails;
import dev.vintem.sdk.model.CreateCardPayment;
import dev.vintem.sdk.model.CreatePixCharge;
import dev.vintem.sdk.model.DeliveryStatus;
import dev.vintem.sdk.model.Payment;
import dev.vintem.sdk.model.PaymentMethod;
import dev.vintem.sdk.model.PaymentStatus;
import dev.vintem.sdk.model.RefundPayment;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ResourcesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final UUID ID = UUID.fromString("7b1e4f0a-2c3d-4e5f-8a9b-0c1d2e3f4a5b");
    private static final UUID OTHER = UUID.fromString("00000000-0000-4000-8000-000000000101");
    private static final CardDetails CARD = new CardDetails("4111111111111111", 12, 2030, "123", "Ana Lima");

    private StubServer stub;

    @AfterEach
    void stop() {
        if (stub != null) {
            stub.close();
        }
    }

    private VintemClient client(StubServer.Handler handler) {
        stub = StubServer.start(handler);
        return VintemClient.builder()
                .apiKey("vk_test_x")
                .baseUrl(stub.url())
                .timeout(Duration.ofSeconds(5))
                .sleeper(d -> {})
                .build();
    }

    private VintemClient answering(int status, String body) {
        return client((req, attempt) -> Reply.json(status, body));
    }

    private StubServer.RecordedRequest request() {
        assertThat(stub.requests).hasSize(1);
        return stub.requests.get(0);
    }

    private static JsonNode json(String body) throws Exception {
        return JSON.readTree(body);
    }

    static String payment(UUID id, String status) {
        return """
                {"id":"%s","method":"CARD","status":"%s","merchantId":"%s","amountMinor":12000,
                 "currency":"BRL","capturedMinor":0,"refundedMinor":0,"description":"Order 1002",
                 "declineReason":null,"risk":{"score":10,"signals":[{"rule":"high_amount","score":10,"reason":"r"}]},
                 "card":{"last4":"1111"},"pix":null,
                 "createdAt":"2026-11-29T10:00:00Z","updatedAt":"2026-11-29T10:00:01Z"}"""
                .formatted(id, status, OTHER);
    }

    private static String list(String... items) {
        return "{\"data\":[" + String.join(",", items) + "]}";
    }

    @Test
    void paymentsCreateCard() throws Exception {
        var client = answering(201, payment(ID, "AUTHORIZED"));

        var result = client.payments().createCard(new CreateCardPayment(12000, "BRL", "Order 1002", CARD),
                RequestOptions.idempotencyKey("order-1002"));

        var req = request();
        assertThat(req.method()).isEqualTo("POST");
        assertThat(req.path()).isEqualTo("/payments/card");
        assertThat(req.header("idempotency-key")).isEqualTo("order-1002");
        assertThat(json(req.body())).isEqualTo(json("""
                {"amountMinor":12000,"currency":"BRL","description":"Order 1002",
                 "card":{"number":"4111111111111111","expMonth":12,"expYear":2030,"cvc":"123","holderName":"Ana Lima"}}"""));
        Payment p = result.value();
        assertThat(result.idempotencyKey()).isEqualTo("order-1002");
        assertThat(p.id()).isEqualTo(ID);
        assertThat(p.method()).isEqualTo(PaymentMethod.CARD);
        assertThat(p.status()).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(p.amountMinor()).isEqualTo(12000L);
        assertThat(p.card().last4()).isEqualTo("1111");
        assertThat(p.risk().signals()).singleElement().satisfies(s -> assertThat(s.rule()).isEqualTo("high_amount"));
        assertThat(p.createdAt()).isEqualTo(Instant.parse("2026-11-29T10:00:00Z"));
    }

    @Test
    void paymentsCreateCardWithoutOptionsGeneratesAKey() {
        var client = answering(201, payment(ID, "AUTHORIZED"));

        var result = client.payments().createCard(new CreateCardPayment(12000, "BRL", "Order 1002", CARD));

        assertThat(request().header("idempotency-key")).isEqualTo(result.idempotencyKey()).isNotBlank();
    }

    @Test
    void paymentsCreatePix() throws Exception {
        var client = answering(201, payment(ID, "PENDING").replace("\"pix\":null",
                "\"pix\":{\"txid\":\"abc\",\"copyPaste\":\"000201\",\"expiresAt\":\"2026-11-29T10:30:00Z\"}"));

        var result = client.payments().createPix(new CreatePixCharge(4590, "BRL", "Coffee", null));

        var req = request();
        assertThat(req.method()).isEqualTo("POST");
        assertThat(req.path()).isEqualTo("/payments/pix");
        assertThat(req.header("idempotency-key")).isNotBlank();
        assertThat(json(req.body())).isEqualTo(json("{\"amountMinor\":4590,\"currency\":\"BRL\",\"description\":\"Coffee\"}"));
        assertThat(result.value().pix().txid()).isEqualTo("abc");
        assertThat(result.value().pix().expiresAt()).isEqualTo(Instant.parse("2026-11-29T10:30:00Z"));
    }

    @Test
    void paymentsGet() {
        var client = answering(200, payment(ID, "CAPTURED"));

        Payment p = client.payments().get(ID);

        assertThat(request().method()).isEqualTo("GET");
        assertThat(request().target()).isEqualTo("/payments/" + ID);
        assertThat(p.status()).isEqualTo(PaymentStatus.CAPTURED);
    }

    @Test
    void paymentsList() {
        var client = answering(200, "{\"data\":[" + payment(ID, "PAID") + "],\"hasMore\":true}");

        var page = client.payments().list(2, OTHER);

        assertThat(request().method()).isEqualTo("GET");
        assertThat(request().path()).isEqualTo("/payments");
        assertThat(request().query()).isEqualTo("limit=2&startingAfter=" + OTHER);
        assertThat(page.hasMore()).isTrue();
        assertThat(page.data()).extracting(Payment::id).containsExactly(ID);
    }

    @Test
    void paymentsListWithoutParametersSendsNoQuery() {
        var client = answering(200, "{\"data\":[],\"hasMore\":false}");

        client.payments().list(null, null);

        assertThat(request().target()).isEqualTo("/payments");
    }

    @Test
    void listAllFollowsStartingAfter() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        var client = client((req, attempt) -> attempt == 1
                ? Reply.json(200, "{\"data\":[" + payment(a, "PAID") + "," + payment(b, "PAID") + "],\"hasMore\":true}")
                : Reply.json(200, "{\"data\":[" + payment(c, "PAID") + "],\"hasMore\":false}"));

        var stream = client.payments().listAll(2);
        assertThat(stub.requests).as("lazy until consumed").isEmpty();
        List<UUID> ids = stream.map(Payment::id).toList();

        assertThat(ids).containsExactly(a, b, c);
        assertThat(stub.requests).hasSize(2);
        assertThat(stub.requests.get(0).query()).isEqualTo("limit=2");
        assertThat(stub.requests.get(1).query()).isEqualTo("limit=2&startingAfter=" + b);
    }

    @Test
    void listAllFetchesOnlyThePagesItNeeds() {
        var client = answering(200, "{\"data\":[" + payment(ID, "PAID") + "],\"hasMore\":true}");

        assertThat(client.payments().listAll(1).findFirst()).isPresent();

        assertThat(stub.requests).hasSize(1);
    }

    @Test
    void paymentsCapture() throws Exception {
        var client = answering(200, payment(ID, "CAPTURED"));

        var result = client.payments().capture(ID, new CapturePayment(5000L), RequestOptions.idempotencyKey("cap-1"));

        var req = request();
        assertThat(req.method()).isEqualTo("POST");
        assertThat(req.path()).isEqualTo("/payments/" + ID + "/capture");
        assertThat(req.header("idempotency-key")).isEqualTo("cap-1");
        assertThat(json(req.body())).isEqualTo(json("{\"amountMinor\":5000}"));
        assertThat(result.value().status()).isEqualTo(PaymentStatus.CAPTURED);
    }

    @Test
    void captureWithoutBodySendsNoBody() {
        var client = answering(200, payment(ID, "CAPTURED"));

        client.payments().capture(ID);

        assertThat(request().body()).isEmpty();
        assertThat(request().header("content-type")).isNull();
        assertThat(request().header("idempotency-key")).isNotBlank();
    }

    @Test
    void paymentsVoid() {
        var client = answering(200, payment(ID, "VOIDED"));

        var result = client.payments().voidPayment(ID, RequestOptions.none());

        assertThat(request().method()).isEqualTo("POST");
        assertThat(request().path()).isEqualTo("/payments/" + ID + "/void");
        assertThat(request().body()).isEmpty();
        assertThat(request().header("idempotency-key")).isEqualTo(result.idempotencyKey());
        assertThat(result.value().status()).isEqualTo(PaymentStatus.VOIDED);
    }

    @Test
    void paymentsRefund() throws Exception {
        var client = answering(200, payment(ID, "PARTIALLY_REFUNDED"));

        var result = client.payments().refund(ID, new RefundPayment(2000), RequestOptions.idempotencyKey("ref-1"));

        assertThat(request().method()).isEqualTo("POST");
        assertThat(request().path()).isEqualTo("/payments/" + ID + "/refunds");
        assertThat(json(request().body())).isEqualTo(json("{\"amountMinor\":2000}"));
        assertThat(result.value().status()).isEqualTo(PaymentStatus.PARTIALLY_REFUNDED);
    }

    @Test
    void webhookEndpointsCreate() throws Exception {
        var client = answering(201, "{\"id\":\"" + ID + "\",\"url\":\"https://shop.example/hooks\","
                + "\"secret\":\"whsec_abc\",\"createdAt\":\"2026-11-29T10:00:00Z\"}");

        var created = client.webhookEndpoints().create("https://shop.example/hooks");

        assertThat(request().method()).isEqualTo("POST");
        assertThat(request().path()).isEqualTo("/webhook-endpoints");
        assertThat(request().header("idempotency-key")).isNull();
        assertThat(json(request().body())).isEqualTo(json("{\"url\":\"https://shop.example/hooks\"}"));
        assertThat(created.secret()).isEqualTo("whsec_abc");
        assertThat(created.toString()).doesNotContain("whsec_abc");
    }

    @Test
    void webhookEndpointsList() {
        var client = answering(200, list("{\"id\":\"" + ID + "\",\"url\":\"u\",\"createdAt\":\"2026-11-29T10:00:00Z\"}"));

        var endpoints = client.webhookEndpoints().list();

        assertThat(request().method()).isEqualTo("GET");
        assertThat(request().path()).isEqualTo("/webhook-endpoints");
        assertThat(endpoints).singleElement().satisfies(e -> assertThat(e.id()).isEqualTo(ID));
    }

    @Test
    void webhookEndpointsDelete() {
        var client = client((req, attempt) -> new Reply(204, Map.of(), ""));

        client.webhookEndpoints().delete(ID);

        assertThat(request().method()).isEqualTo("DELETE");
        assertThat(request().path()).isEqualTo("/webhook-endpoints/" + ID);
    }

    private static String delivery(String extra) {
        return ("{\"id\":\"%s\",\"endpointId\":\"%s\",\"eventId\":\"%s\",\"eventType\":\"payment.captured\","
                + "\"payload\":{\"id\":\"e1\",\"type\":\"payment.captured\"},\"status\":\"FAILED\",\"attemptCount\":8,"
                + "\"nextAttemptAt\":null,\"lastResponseStatus\":500,\"lastError\":null,"
                + "\"createdAt\":\"2026-11-29T10:00:00Z\",\"completedAt\":\"2026-11-29T12:00:00Z\"%s}")
                .formatted(ID, OTHER, OTHER, extra);
    }

    @Test
    void webhookDeliveriesList() {
        var client = answering(200, list(delivery("")));

        var deliveries = client.webhookDeliveries().list(OTHER, DeliveryStatus.FAILED, 5);

        assertThat(request().method()).isEqualTo("GET");
        assertThat(request().path()).isEqualTo("/webhook-deliveries");
        assertThat(request().query()).isEqualTo("endpointId=" + OTHER + "&status=FAILED&limit=5");
        assertThat(deliveries).singleElement().satisfies(d -> {
            assertThat(d.status()).isEqualTo(DeliveryStatus.FAILED);
            assertThat(d.payload().path("type").asText()).isEqualTo("payment.captured");
            assertThat(d.lastResponseStatus()).isEqualTo(500);
            assertThat(d.attempts()).isNull();
        });
    }

    @Test
    void webhookDeliveriesGet() {
        var client = answering(200, delivery(",\"attempts\":[{\"attemptedAt\":\"2026-11-29T10:00:00Z\","
                + "\"responseStatus\":null,\"error\":\"connect timed out\",\"durationMs\":10000}]"));

        var d = client.webhookDeliveries().get(ID);

        assertThat(request().method()).isEqualTo("GET");
        assertThat(request().path()).isEqualTo("/webhook-deliveries/" + ID);
        assertThat(d.attempts()).singleElement().satisfies(a -> {
            assertThat(a.error()).isEqualTo("connect timed out");
            assertThat(a.durationMs()).isEqualTo(10000);
        });
    }

    @Test
    void webhookDeliveriesRetry() {
        var client = answering(202, delivery("").replace("FAILED", "PENDING"));

        var d = client.webhookDeliveries().retry(ID);

        assertThat(request().method()).isEqualTo("POST");
        assertThat(request().path()).isEqualTo("/webhook-deliveries/" + ID + "/retry");
        assertThat(request().header("idempotency-key")).isNull();
        assertThat(d.status()).isEqualTo(DeliveryStatus.PENDING);
    }

    @Test
    void apiKeysCreate() throws Exception {
        var client = answering(201, "{\"id\":\"" + ID + "\",\"label\":\"ci\",\"hint\":\"0001\","
                + "\"createdAt\":\"2026-11-29T10:00:00Z\",\"key\":\"vk_test_secret0001\"}");

        var issued = client.apiKeys().create("ci");

        assertThat(request().method()).isEqualTo("POST");
        assertThat(request().path()).isEqualTo("/api-keys");
        assertThat(json(request().body())).isEqualTo(json("{\"label\":\"ci\"}"));
        assertThat(issued.key()).isEqualTo("vk_test_secret0001");
        assertThat(issued.toString()).doesNotContain("vk_test_secret0001");
    }

    @Test
    void apiKeysList() {
        var client = answering(200, list("{\"id\":\"" + ID + "\",\"label\":\"ci\",\"hint\":\"0001\","
                + "\"createdAt\":\"2026-11-29T10:00:00Z\",\"lastUsedAt\":null,\"revokedAt\":\"2026-11-29T11:00:00Z\"}"));

        var keys = client.apiKeys().list();

        assertThat(request().method()).isEqualTo("GET");
        assertThat(request().path()).isEqualTo("/api-keys");
        assertThat(keys).singleElement().satisfies(k -> {
            assertThat(k.lastUsedAt()).isNull();
            assertThat(k.revokedAt()).isEqualTo(Instant.parse("2026-11-29T11:00:00Z"));
        });
    }

    @Test
    void apiKeysRevoke() {
        var client = client((req, attempt) -> new Reply(204, Map.of(), ""));

        client.apiKeys().revoke(ID);

        assertThat(request().method()).isEqualTo("DELETE");
        assertThat(request().path()).isEqualTo("/api-keys/" + ID);
    }

    private static final String BLOCKED =
            "{\"id\":\"" + ID + "\",\"cardLast4\":\"0051\",\"reason\":\"chargeback\",\"createdAt\":\"2026-11-29T10:00:00Z\"}";

    @Test
    void blockedCardsBlock() throws Exception {
        var client = answering(201, BLOCKED);

        BlockedCard blocked = client.blockedCards().block(OTHER, "chargeback");

        assertThat(request().method()).isEqualTo("POST");
        assertThat(request().path()).isEqualTo("/risk/blocked-cards");
        assertThat(json(request().body())).isEqualTo(json("{\"paymentId\":\"" + OTHER + "\",\"reason\":\"chargeback\"}"));
        assertThat(blocked.cardLast4()).isEqualTo("0051");
    }

    @Test
    void blockedCardsList() {
        var client = answering(200, list(BLOCKED));

        assertThat(client.blockedCards().list()).extracting(BlockedCard::id).containsExactly(ID);
        assertThat(request().method()).isEqualTo("GET");
        assertThat(request().path()).isEqualTo("/risk/blocked-cards");
    }

    @Test
    void blockedCardsUnblock() {
        var client = client((req, attempt) -> new Reply(204, Map.of(), ""));

        client.blockedCards().unblock(ID);

        assertThat(request().method()).isEqualTo("DELETE");
        assertThat(request().path()).isEqualTo("/risk/blocked-cards/" + ID);
    }

    @Test
    void sandboxPayPix() {
        var client = answering(200, payment(ID, "PAID"));

        Payment p = client.sandbox().payPix("E2E 1/2");

        assertThat(request().method()).isEqualTo("POST");
        assertThat(request().path()).isEqualTo("/sandbox/pix/E2E%201%2F2/pay");
        assertThat(p.status()).isEqualTo(PaymentStatus.PAID);
    }

    @Test
    void sandboxSendsNoAuthorization() {
        var client = answering(200, payment(ID, "PAID"));

        client.sandbox().payPix("abc");

        assertThat(request().header("authorization")).isNull();
    }

    @Test
    void unknownStatusMapsToUnknown() {
        var client = answering(200, payment(ID, "CHARGEBACK").replace("\"method\":\"CARD\"", "\"method\":\"BOLETO\"")
                .replace("\"currency\"", "\"extra\":1,\"currency\""));

        Payment p = client.payments().get(ID);

        assertThat(p.status()).isEqualTo(PaymentStatus.UNKNOWN);
        assertThat(p.method()).isEqualTo(PaymentMethod.UNKNOWN);
        assertThat(p.id()).isEqualTo(ID);
    }

    @Test
    void cardDetailsToStringHidesNumber() {
        assertThat(CARD.toString()).isEqualTo("CardDetails[last4=1111]");
        assertThat(new CreateCardPayment(1, "BRL", "d", CARD).toString())
                .doesNotContain("4111111111111111")
                .doesNotContain("123,");
    }

    @Test
    void errorsFromResourcesAreTyped() {
        var client = client((req, attempt) -> Reply.problem(404, "payment-not-found"));

        var error = catchThrowableOfType(VintemApiException.class,
                () -> client.payments().get(ID));

        assertThat(error.code()).isEqualTo("payment-not-found");
        assertThat(error.status()).isEqualTo(404);
    }
}
