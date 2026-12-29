package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.UUID;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;

import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.EstimateReservationResultPort;

@ApplicationScoped
public class EstimateResultDecoder {
    @Inject
    ObjectMapper mapper;
    private Map<String, JsonSchema> schemas;

    @PostConstruct
    void initialize() {
        var config = new SchemaValidatorsConfig();
        config.setFormatAssertionsEnabled(true);
        var factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
        schemas = Map.ofEntries(
                Map.entry("estimate.created", load(factory, config, "estimate-created")),
                Map.entry("estimate.creation-failed", load(factory, config, "estimate-creation-failed")),
                Map.entry("parts.reserved", load(factory, config, "parts-reserved")),
                Map.entry("estimate.cancelled", load(factory, config, "estimate-cancelled")),
                Map.entry("estimate.sent-to-customer", load(factory, config, "estimate-sent-to-customer")),
                Map.entry("execution.enqueued", load(factory, config, "execution-enqueued")),
                Map.entry("execution.completed", load(factory, config, "execution-completed")),
                Map.entry("execution.failed", load(factory, config, "execution-failed")),
                Map.entry("parts.released", load(factory, config, "parts-released")),
                Map.entry("billing.charge-issued", load(factory, config, "billing-charge-issued")),
                Map.entry("payment.confirmed", load(factory, config, "payment-confirmed")),
                Map.entry("payment.declined", load(factory, config, "payment-declined")));
    }

    public EstimateResultJournal.Event decode(String payload) {
        try {
            JsonNode root = mapper.readTree(payload);
            if (root == null || !root.isObject()) {
                throw new IllegalArgumentException("Envelope de evento inválido");
            }
            String type = root.path("type").asText();
            JsonSchema schema = schemas.get(type);
            if (schema == null || !schema.validate(root).isEmpty()) {
                throw new IllegalArgumentException("Evento não corresponde ao contrato provisório");
            }
            JsonNode data = root.path("data");
            boolean created = "estimate.created".equals(type);
            return new EstimateResultJournal.Event(uuid(root, "eventId"), uuid(root, "workOrderId"),
                    uuid(root, "causationId"), uuid(root, "sagaId"), uuid(root, "correlationId"),
                    created ? uuid(data, "estimateId") : null, created ? mapper.writeValueAsString(data) : null,
                    created ? null : data.path("code").asText(), created ? null : data.path("message").asText());
        } catch (IOException exception) {
            throw new IllegalArgumentException("JSON de evento inválido", exception);
        }
    }

    public boolean isReservationResult(String payload) {
        try {
            String type = mapper.readTree(payload).path("type").asText();
            return java.util.Set.of("parts.reserved", "estimate.cancelled", "estimate.sent-to-customer",
                    "execution.enqueued", "parts.released", "execution.failed").contains(type);
        } catch (IOException exception) {
            throw new IllegalArgumentException("JSON de evento inválido", exception);
        }
    }

    public EstimateReservationResultPort.Event decodeReservationResult(String payload) {
        try {
            JsonNode root = mapper.readTree(payload);
            String type = root.path("type").asText();
            JsonSchema schema = schemas.get(type);
            if (schema == null || !schema.validate(root).isEmpty()) {
                throw new IllegalArgumentException("Evento não corresponde ao contrato de reserva");
            }
            JsonNode data = root.path("data");
            return new EstimateReservationResultPort.Event(uuid(root, "eventId"), type,
                    uuid(root, "workOrderId"), uuid(root, "causationId"), uuid(root, "sagaId"),
                    uuid(root, "correlationId"), uuid(data, "estimateId"),
                    data.has("reservationId") ? uuid(data, "reservationId") : null,
                    data.has("code") ? data.path("code").asText() : null,
                    data.has("reason") ? data.path("reason").asText() : null);
        } catch (IOException exception) {
            throw new IllegalArgumentException("JSON de evento inválido", exception);
        }
    }

    public EstimateReservationResultPort.CompletionEvent decodeExecutionCompleted(String payload) {
        try {
            JsonNode root = mapper.readTree(payload);
            JsonSchema schema = schemas.get("execution.completed");
            if (root == null || schema == null || !schema.validate(root).isEmpty()) {
                throw new IllegalArgumentException("Evento não corresponde ao contrato execution.completed v1");
            }
            JsonNode data = root.path("data");
            java.math.BigDecimal finalAmount = data.has("finalAmount")
                    ? data.path("finalAmount").decimalValue() : null;
            return new EstimateReservationResultPort.CompletionEvent(uuid(root, "eventId"),
                    uuid(root, "workOrderId"), uuid(root, "causationId"), uuid(root, "sagaId"),
                    uuid(root, "correlationId"), uuid(data, "estimateId"), finalAmount);
        } catch (IOException exception) {
            throw new IllegalArgumentException("JSON de evento inválido", exception);
        }
    }

    public boolean isExecutionCompleted(String payload) {
        try {
            return "execution.completed".equals(mapper.readTree(payload).path("type").asText());
        } catch (IOException exception) {
            throw new IllegalArgumentException("JSON de evento inválido", exception);
        }
    }

    public boolean isExecutionFailed(String payload) {
        try {
            return "execution.failed".equals(mapper.readTree(payload).path("type").asText());
        } catch (IOException exception) {
            throw new IllegalArgumentException("JSON de evento inválido", exception);
        }
    }

    public boolean isPaymentEvent(String payload) {
        try {
            return java.util.Set.of("billing.charge-issued", "payment.confirmed", "payment.declined")
                    .contains(mapper.readTree(payload).path("type").asText());
        } catch (IOException exception) {
            throw new IllegalArgumentException("JSON de evento inválido", exception);
        }
    }

    public br.com.fiap.postech.soat16.fase1.workorder.application.port.out.PaymentEventPort.Event decodePaymentEvent(
            String payload) {
        try {
            JsonNode root = mapper.readTree(payload);
            String type = root.path("type").asText();
            JsonSchema schema = schemas.get(type);
            if (schema == null || !schema.validate(root).isEmpty()) {
                throw new IllegalArgumentException("Evento não corresponde ao contrato de pagamento");
            }
            JsonNode data = root.path("data");
            return new br.com.fiap.postech.soat16.fase1.workorder.application.port.out.PaymentEventPort.Event(
                    uuid(root, "eventId"), type, uuid(root, "workOrderId"), uuid(root, "causationId"),
                    uuid(root, "sagaId"), uuid(root, "correlationId"), uuid(data, "estimateId"),
                    uuid(data, "chargeId"), data.path("amount").decimalValue(), data.path("currency").asText());
        } catch (IOException exception) {
            throw new IllegalArgumentException("JSON de evento inválido", exception);
        }
    }

    private UUID uuid(JsonNode node, String field) {
        return UUID.fromString(node.path(field).asText());
    }

    private JsonSchema load(JsonSchemaFactory factory, SchemaValidatorsConfig config, String name) {
        try (InputStream input = getClass().getResourceAsStream("/events/v1/" + name + ".schema.json")) {
            if (input == null) {
                throw new IllegalStateException("Schema ausente: " + name);
            }
            return factory.getSchema(input, config);
        } catch (IOException exception) {
            throw new IllegalStateException("Falha ao carregar schema: " + name, exception);
        }
    }
}
