package dev.vintem.sdk;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import dev.vintem.sdk.model.ApiKey;
import dev.vintem.sdk.model.BlockCard;
import dev.vintem.sdk.model.BlockedCard;
import dev.vintem.sdk.model.CapturePayment;
import dev.vintem.sdk.model.CardDetails;
import dev.vintem.sdk.model.CardSummary;
import dev.vintem.sdk.model.CreateCardPayment;
import dev.vintem.sdk.model.CreatePixCharge;
import dev.vintem.sdk.model.CreatedWebhookEndpoint;
import dev.vintem.sdk.model.DeliveryAttempt;
import dev.vintem.sdk.model.DeliveryStatus;
import dev.vintem.sdk.model.IssuedApiKey;
import dev.vintem.sdk.model.Payment;
import dev.vintem.sdk.model.PaymentMethod;
import dev.vintem.sdk.model.PaymentPage;
import dev.vintem.sdk.model.PaymentStatus;
import dev.vintem.sdk.model.PixDetails;
import dev.vintem.sdk.model.RefundPayment;
import dev.vintem.sdk.model.RiskAssessment;
import dev.vintem.sdk.model.RiskSignal;
import dev.vintem.sdk.model.WebhookDelivery;
import dev.vintem.sdk.model.WebhookEndpoint;
import dev.vintem.sdk.webhook.WebhookEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The handwritten models must match {@code openapi/vintem-payments.yaml}; drift fails here. */
class SpecConformanceTest {

    static final Map<String, Class<? extends Record>> RECORDS = Map.ofEntries(
            entry("Payment", Payment.class),
            entry("CardSummary", CardSummary.class),
            entry("PixDetails", PixDetails.class),
            entry("RiskAssessment", RiskAssessment.class),
            entry("RiskSignal", RiskSignal.class),
            entry("PaymentPage", PaymentPage.class),
            entry("CardDetails", CardDetails.class),
            entry("CreateCardPayment", CreateCardPayment.class),
            entry("CreatePixCharge", CreatePixCharge.class),
            entry("CapturePayment", CapturePayment.class),
            entry("RefundPayment", RefundPayment.class),
            entry("WebhookEndpoint", WebhookEndpoint.class),
            entry("CreatedWebhookEndpoint", CreatedWebhookEndpoint.class),
            entry("WebhookDelivery", WebhookDelivery.class),
            entry("DeliveryAttempt", DeliveryAttempt.class),
            entry("ApiKey", ApiKey.class),
            entry("IssuedApiKey", IssuedApiKey.class),
            entry("BlockCard", BlockCard.class),
            entry("BlockedCard", BlockedCard.class),
            entry("PaymentEvent", WebhookEvent.class),
            entry("RefundSummary", WebhookEvent.Refund.class),
            // {data: [...]} wrappers; the resources return the list itself
            entry("WebhookEndpointList", ListResponse.class),
            entry("WebhookDeliveryList", ListResponse.class),
            entry("ApiKeyList", ListResponse.class),
            entry("BlockedCardList", ListResponse.class));

    static final Map<String, Class<? extends Enum<?>>> ENUMS = Map.of(
            "PaymentMethod", PaymentMethod.class,
            "PaymentStatus", PaymentStatus.class,
            "DeliveryStatus", DeliveryStatus.class);

    /** Spec schemas with no Java type of their own, and why. */
    static final Set<String> NOT_MAPPED = Set.of(
            "AmountMinor", // a long
            "Currency", // a String
            "CreateWebhookEndpoint", // WebhookEndpoints.create(String url)
            "CreateApiKey", // ApiKeys.create(String label)
            "Problem", // read into VintemApiException
            "PaymentEventType"); // a String with WebhookEvent constants, see paymentEventTypesMatchWebhookEventConstants

    private static final JsonNode SCHEMAS = loadSchemas();

    private static JsonNode loadSchemas() {
        Path spec = Path.of(System.getProperty("vintem.repoRoot", "..")).resolve("openapi/vintem-payments.yaml");
        try {
            return new ObjectMapper(new YAMLFactory()).readTree(spec.toFile()).path("components").path("schemas");
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Cannot read " + spec.toAbsolutePath(), e);
        }
    }

    static Stream<Arguments> records() {
        return RECORDS.entrySet().stream().map(e -> Arguments.of(e.getKey(), e.getValue()));
    }

    static Stream<Arguments> enums() {
        return ENUMS.entrySet().stream().map(e -> Arguments.of(e.getKey(), e.getValue()));
    }

    private static Set<String> specProperties(String schema) {
        JsonNode properties = SCHEMAS.path(schema).path("properties");
        assertThat(properties.isObject()).as("%s has properties in the spec", schema).isTrue();
        var names = new HashSet<String>();
        properties.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static Set<String> components(Class<? extends Record> type) {
        return Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).collect(Collectors.toSet());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("records")
    void recordComponentsMatchSpecProperties(String schema, Class<? extends Record> type) {
        assertThat(components(type)).as(schema).isEqualTo(specProperties(schema));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("records")
    void int64AmountsAreLongs(String schema, Class<? extends Record> type) {
        for (RecordComponent component : type.getRecordComponents()) {
            JsonNode property = SCHEMAS.path(schema).path("properties").path(component.getName());
            boolean int64 = property.path("format").asText().equals("int64")
                    || property.path("$ref").asText().equals("#/components/schemas/AmountMinor");
            if (int64) {
                assertThat(component.getType()).as("%s.%s", schema, component.getName()).isIn(long.class, Long.class);
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("enums")
    void enumConstantsMatchSpecValuesPlusUnknown(String schema, Class<? extends Enum<?>> type) throws Exception {
        var specValues = new HashSet<String>();
        SCHEMAS.path(schema).path("enum").forEach(v -> specValues.add(v.asText()));
        var javaValues = Arrays.stream(type.getEnumConstants()).map(Enum::name).collect(Collectors.toSet());

        assertThat(javaValues).as(schema).contains("UNKNOWN");
        javaValues.remove("UNKNOWN");
        assertThat(javaValues).as(schema).isEqualTo(specValues);
        assertThat(type.getField("UNKNOWN").isAnnotationPresent(JsonEnumDefaultValue.class)).isTrue();
    }

    @Test
    void paymentEventTypesMatchWebhookEventConstants() throws Exception {
        var specValues = new HashSet<String>();
        SCHEMAS.path("PaymentEventType").path("enum").forEach(v -> specValues.add(v.asText()));
        var constants = new HashSet<String>();
        for (Field field : WebhookEvent.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                constants.add((String) field.get(null));
            }
        }

        assertThat(constants).isEqualTo(specValues);
    }

    @Test
    void everySpecSchemaIsMappedOrListedAsNotMapped() {
        var specSchemas = new HashSet<String>();
        SCHEMAS.fieldNames().forEachRemaining(specSchemas::add);
        var known = new HashSet<String>(RECORDS.keySet());
        known.addAll(ENUMS.keySet());

        assertThat(known).doesNotContainAnyElementsOf(NOT_MAPPED);
        known.addAll(NOT_MAPPED);
        assertThat(known).as("Java side versus spec schemas").isEqualTo(specSchemas);
    }
}
