package dev.vintem.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.vintem.sdk.model.CardDetails;
import dev.vintem.sdk.model.CreateCardPayment;
import dev.vintem.sdk.model.CreatePixCharge;
import dev.vintem.sdk.model.Payment;
import dev.vintem.sdk.model.PaymentStatus;
import dev.vintem.sdk.model.RefundPayment;
import dev.vintem.sdk.model.WebhookEndpoint;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Runs against a real vintem started with its compose file ({@code scripts/e2e.sh}). */
@EnabledIfEnvironmentVariable(named = "VINTEM_E2E_BASE_URL", matches = ".+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class E2eTest {

    private static final List<UUID> CREATED = new ArrayList<>();

    private final VintemClient client = VintemClient.builder()
            .baseUrl(URI.create(System.getenv("VINTEM_E2E_BASE_URL")))
            .apiKey(Objects.requireNonNullElse(System.getenv("VINTEM_E2E_API_KEY"),
                    "vk_test_SamplePadariaCentralSandbox00001"))
            .build();

    private static CardDetails card(String number) {
        return new CardDetails(number, 12, 2030, "123", "Ana Lima");
    }

    @Test
    @Order(1)
    void createsAPixChargeAndPaysItInTheSandbox() {
        Payment charge = client.payments().createPix(new CreatePixCharge(4590, "BRL", "E2E Pix", null)).value();
        assertThat(charge.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(charge.pix().txid()).hasSize(25);

        assertThat(client.sandbox().payPix(charge.pix().txid()).status()).isEqualTo(PaymentStatus.PAID);
        CREATED.add(charge.id());
    }

    @Test
    @Order(2)
    void authorizesReplaysCapturesAndRefundsACardPayment() {
        String key = "e2e-" + UUID.randomUUID();
        var input = new CreateCardPayment(12000, "BRL", "E2E card", card("4111111111111111"));
        Idempotent<Payment> first = client.payments().createCard(input, RequestOptions.idempotencyKey(key));
        assertThat(first.value().status()).isEqualTo(PaymentStatus.AUTHORIZED);
        assertThat(first.replayed()).isFalse();

        Idempotent<Payment> again = client.payments().createCard(input, RequestOptions.idempotencyKey(key));
        assertThat(again.replayed()).isTrue();
        assertThat(again.value().id()).isEqualTo(first.value().id());

        var different = new CreateCardPayment(12001, "BRL", "E2E card", card("4111111111111111"));
        var conflict = catchThrowableOfType(VintemApiException.class,
                () -> client.payments().createCard(different, RequestOptions.idempotencyKey(key)));
        assertThat(conflict.status()).isEqualTo(409);
        assertThat(conflict.code()).isEqualTo("idempotency-conflict");

        UUID id = first.value().id();
        assertThat(client.payments().capture(id).value().status()).isEqualTo(PaymentStatus.CAPTURED);
        Payment refunded = client.payments().refund(id, new RefundPayment(2000)).value();
        assertThat(refunded.status()).isEqualTo(PaymentStatus.PARTIALLY_REFUNDED);
        assertThat(refunded.refundedMinor()).isEqualTo(2000);

        var tooMuch = catchThrowableOfType(VintemApiException.class,
                () -> client.payments().refund(id, new RefundPayment(999_999)));
        assertThat(tooMuch.code()).isEqualTo("amount-exceeds-available");
        CREATED.add(id);
    }

    @Test
    @Order(3)
    void reportsAProcessorDeclineAsADeclinedPayment() {
        Payment declined = client.payments()
                .createCard(new CreateCardPayment(1500, "BRL", "E2E decline", card("4000000000000051")))
                .value();
        assertThat(declined.status()).isEqualTo(PaymentStatus.DECLINED);
        assertThat(declined.declineReason()).isEqualTo("insufficient_funds");
        CREATED.add(declined.id());
    }

    @Test
    @Order(4)
    void pagesThroughEveryPayment() {
        Set<UUID> seen = new HashSet<>();
        client.payments().listAll(2)
                .map(Payment::id)
                .takeWhile(id -> !seen.containsAll(CREATED))
                .forEach(seen::add);
        assertThat(seen).containsAll(CREATED);
    }

    @Test
    @Order(5)
    void managesAWebhookEndpointAndMapsNotFoundErrors() {
        var endpoint = client.webhookEndpoints().create("http://host.docker.internal:9/none");
        assertThat(endpoint.secret()).startsWith("whsec_");
        assertThat(client.webhookEndpoints().list()).extracting(WebhookEndpoint::id).contains(endpoint.id());
        client.webhookEndpoints().delete(endpoint.id());

        var missing = catchThrowableOfType(VintemApiException.class, () -> client.payments().get(UUID.randomUUID()));
        assertThat(missing.status()).isEqualTo(404);
        assertThat(missing.code()).isEqualTo("payment-not-found");
    }
}
