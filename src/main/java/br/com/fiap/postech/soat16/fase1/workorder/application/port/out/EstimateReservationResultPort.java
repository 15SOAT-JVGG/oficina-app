package br.com.fiap.postech.soat16.fase1.workorder.application.port.out;

import java.util.UUID;

import io.smallrye.mutiny.Uni;

/** Persiste a inbox e o resultado da reserva na transação corrente. */
@FunctionalInterface
public interface EstimateReservationResultPort {
    enum Outcome { APPLIED, DUPLICATE, IGNORED }

    record Event(UUID eventId, String type, UUID workOrderId, UUID causationId,
            UUID sagaId, UUID correlationId, UUID estimateId, UUID reservationId,
            String code, String reason) {
        public Event {
            if (eventId == null || workOrderId == null || causationId == null || sagaId == null
                    || correlationId == null || estimateId == null
                    || !java.util.Set.of("parts.reserved", "estimate.cancelled", "estimate.sent-to-customer",
                            "execution.enqueued", "parts.released", "execution.failed").contains(type)) {
                throw new IllegalArgumentException("Resultado de reserva inválido");
            }
            if (("parts.reserved".equals(type) || "execution.enqueued".equals(type)
                    || "parts.released".equals(type)) && !estimateId.equals(reservationId)) {
                throw new IllegalArgumentException("reservationId deve corresponder ao estimateId");
            }
            if ("estimate.cancelled".equals(type)
                    && (code == null || code.isBlank() || reason == null || reason.isBlank())) {
                throw new IllegalArgumentException("Cancelamento exige code e message");
            }
            if ("parts.released".equals(type)
                    && !("CUSTOMER_REJECTION".equals(reason) || "ESTIMATE_EXPIRED".equals(reason))) {
                throw new IllegalArgumentException("Liberação exige CUSTOMER_REJECTION ou ESTIMATE_EXPIRED");
            }
            if ("execution.failed".equals(type)
                    && (code == null || code.isBlank() || reason == null || reason.isBlank())) {
                throw new IllegalArgumentException("Falha da execução exige code e reason");
            }
        }
    }

    record CompletionEvent(UUID eventId, UUID workOrderId, UUID causationId, UUID sagaId,
            UUID correlationId, UUID estimateId, java.math.BigDecimal finalAmount) {
        public CompletionEvent {
            if (eventId == null || workOrderId == null || causationId == null || sagaId == null
                    || correlationId == null || estimateId == null
                    || finalAmount != null && finalAmount.signum() <= 0) {
                throw new IllegalArgumentException("Evento de conclusão inválido");
            }
        }
    }

    Uni<Outcome> record(Event event);

    default Uni<Outcome> recordCompletion(CompletionEvent event) {
        return Uni.createFrom().failure(new UnsupportedOperationException("Conclusão de execução indisponível"));
    }
}
