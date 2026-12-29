package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class EstimateResultDecoderTest {
    private final EstimateResultDecoder decoder = createDecoder();

    private EstimateResultDecoder createDecoder() {
        var result = new EstimateResultDecoder();
        result.mapper = new ObjectMapper();
        result.initialize();
        return result;
    }

    @Test
    void acceptsCreatedAndFailedExamples() throws Exception {
        var created = decoder.decode(example("estimate-created"));
        assertNotNull(created.estimateId());
        assertNotNull(created.estimateData());
        assertNull(created.failureCode());
        var failed = decoder.decode(example("estimate-creation-failed"));
        assertEquals("PART_NOT_FOUND", failed.failureCode());
        assertEquals("Peça não encontrada", failed.failureMessage());
        assertNull(failed.estimateId());
    }

    @Test
    void rejectsInvalidJsonUnsupportedTypesAndInvalidSchema() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> decoder.decode("{"));
        assertThrows(IllegalArgumentException.class, () -> decoder.decode("null"));
        assertThrows(IllegalArgumentException.class, () -> decoder.decode("{\"type\":\"unknown\"}"));
        String invalid = example("estimate-created").replace("33335831-f3c9-49b7-8f49-3af66b710570", "not-a-uuid");
        assertThrows(IllegalArgumentException.class, () -> decoder.decode(invalid));
    }

    @Test
    void decodesReservationResultsAgainstVersionedSchemas() throws Exception {
        var reserved = decoder.decodeReservationResult(example("parts-reserved"));
        assertEquals("parts.reserved", reserved.type());
        assertEquals(reserved.estimateId(), reserved.reservationId());
        var cancelled = decoder.decodeReservationResult(example("estimate-cancelled"));
        assertEquals("estimate.cancelled", cancelled.type());
        assertEquals("INSUFFICIENT_STOCK", cancelled.code());
        assertEquals("Stock unavailable", cancelled.reason());
        assertEquals("estimate.sent-to-customer",
                decoder.decodeReservationResult(example("estimate-sent-to-customer")).type());
        assertEquals("execution.enqueued",
                decoder.decodeReservationResult(example("execution-enqueued")).type());
        assertEquals("CUSTOMER_REJECTION",
                decoder.decodeReservationResult(example("parts-released")).reason());
        assertEquals("ESTIMATE_EXPIRED",
                decoder.decodeReservationResult(example("parts-released-estimate-expired")).reason());
    }

    @Test
    void detectsReservationTypesAndRejectsMalformedReservationMessages() throws Exception {
        String reserved = example("parts-reserved");
        String cancelled = example("estimate-cancelled");
        String sent = example("estimate-sent-to-customer");
        String enqueued = example("execution-enqueued");
        String released = example("parts-released");
        String expiredRelease = example("parts-released-estimate-expired");
        assertTrue(decoder.isReservationResult(reserved));
        assertTrue(decoder.isReservationResult(cancelled));
        assertTrue(decoder.isReservationResult(sent));
        assertTrue(decoder.isReservationResult(enqueued));
        assertTrue(decoder.isReservationResult(released));
        assertTrue(decoder.isReservationResult(expiredRelease));
        String failed = example("execution-failed");
        assertTrue(decoder.isExecutionFailed(failed));
        assertThrows(IllegalArgumentException.class, () -> decoder.isExecutionFailed("{"));
        assertEquals("execution.failed", decoder.decodeReservationResult(failed).type());
        assertEquals("EXECUTION_FAILED", decoder.decodeReservationResult(failed).code());
        assertFalse(decoder.isReservationResult("{\"type\":\"estimate.expired\"}"));
        assertFalse(decoder.isReservationResult(example("estimate-created")));
        assertThrows(IllegalArgumentException.class, () -> decoder.isReservationResult("{"));
        assertThrows(IllegalArgumentException.class, () -> decoder.decodeReservationResult("{"));
        assertThrows(IllegalArgumentException.class,
                () -> decoder.decodeReservationResult("{\"type\":\"unsupported\"}"));
        assertThrows(IllegalArgumentException.class,
                () -> decoder.decodeReservationResult(reserved.replace("parts.reserved", "estimate.cancelled")));
    }

    @Test
    void decodesExecutionCompletionWithOptionalFinalAmount() throws Exception {
        String payload = example("execution-completed");
        var completion = decoder.decodeExecutionCompleted(payload);
        assertEquals(0, new java.math.BigDecimal("125.50").compareTo(completion.finalAmount()));
        assertTrue(decoder.isExecutionCompleted(payload));

        var estimatedAmount = (com.fasterxml.jackson.databind.node.ObjectNode)
                new ObjectMapper().readTree(payload);
        ((com.fasterxml.jackson.databind.node.ObjectNode) estimatedAmount.get("data")).remove("finalAmount");
        assertNull(decoder.decodeExecutionCompleted(new ObjectMapper().writeValueAsString(estimatedAmount)).finalAmount());
        assertFalse(decoder.isExecutionCompleted(example("estimate-created")));
        assertThrows(IllegalArgumentException.class, () -> decoder.decodeExecutionCompleted("{"));
        assertThrows(IllegalArgumentException.class, () -> decoder.isExecutionCompleted("{"));
        assertThrows(IllegalArgumentException.class,
                () -> decoder.decodeExecutionCompleted(payload.replace("125.50", "0")));
    }

    @Test
    void decodesPaymentEventsAndIdentifiesTheirTypes() throws Exception {
        String chargeIssued = example("billing-charge-issued");
        var charge = decoder.decodePaymentEvent(chargeIssued);
        assertEquals("billing.charge-issued", charge.type());
        assertNotNull(charge.chargeId());
        assertEquals(0, new java.math.BigDecimal("125.50").compareTo(charge.amount()));
        assertEquals("BRL", charge.currency());
        assertTrue(decoder.isPaymentEvent(chargeIssued));

        String confirmed = example("payment-confirmed");
        assertEquals("payment.confirmed", decoder.decodePaymentEvent(confirmed).type());
        assertTrue(decoder.isPaymentEvent(confirmed));
        String declined = example("payment-declined");
        assertEquals("payment.declined", decoder.decodePaymentEvent(declined).type());
        assertTrue(decoder.isPaymentEvent(declined));
        assertFalse(decoder.isPaymentEvent(example("estimate-created")));
        assertThrows(IllegalArgumentException.class, () -> decoder.isPaymentEvent("{"));
        assertThrows(IllegalArgumentException.class, () -> decoder.decodePaymentEvent("{"));
        assertThrows(IllegalArgumentException.class,
                () -> decoder.decodePaymentEvent(chargeIssued.replace("125.50", "0")));
        assertThrows(IllegalArgumentException.class,
                () -> decoder.decodePaymentEvent(chargeIssued.replace("billing.charge-issued", "payment.unknown")));
    }

    private String example(String name) throws Exception {
        return Files.readString(Path.of("docs/events/v1", name + ".example.json"));
    }
}
