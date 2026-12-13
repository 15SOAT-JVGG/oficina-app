package br.com.fiap.postech.soat16.fase1.workorder.application.port.out;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class EstimateReservationResultPortTest {
    private final UUID eventId = UUID.randomUUID();
    private final UUID workOrderId = UUID.randomUUID();
    private final UUID causationId = UUID.randomUUID();
    private final UUID sagaId = UUID.randomUUID();
    private final UUID correlationId = UUID.randomUUID();
    private final UUID estimateId = UUID.randomUUID();

    @Test
    void rejectsUnsupportedResultType() {
        assertThrows(IllegalArgumentException.class, () -> event("unsupported", estimateId, estimateId, null, null));
    }

    @Test
    void requiresReservationIdToMatchEstimateId() {
        assertThrows(IllegalArgumentException.class, () -> event("execution.enqueued", estimateId, UUID.randomUUID(), null, null));
    }

    @Test
    void cancellationRequiresCodeAndReason() {
        assertThrows(IllegalArgumentException.class, () -> event("estimate.cancelled", estimateId, null, null, null));
    }

    @Test
    void releaseRejectsUnknownReason() {
        assertThrows(IllegalArgumentException.class, () -> event("parts.released", estimateId, estimateId, null, "OTHER"));
    }

    @Test
    void acceptsEstimateExpirationReason() {
        assertDoesNotThrow(() -> event("parts.released", estimateId, estimateId, null, "ESTIMATE_EXPIRED"));
    }

    @Test
    void executionFailureRequiresCodeAndReason() {
        assertThrows(IllegalArgumentException.class, () -> event("execution.failed", estimateId, null, null, null));
    }

    private EstimateReservationResultPort.Event event(String type, UUID estimate, UUID reservation,
            String code, String reason) {
        return new EstimateReservationResultPort.Event(eventId, type, workOrderId, causationId, sagaId,
                correlationId, estimate, reservation, code, reason);
    }
}
