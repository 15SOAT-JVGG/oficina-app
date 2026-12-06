package br.com.fiap.postech.soat16.fase1.workorder.application.port.out;

import java.util.UUID;

import io.smallrye.mutiny.Uni;

/** Persiste a inbox e o resultado da reserva na transação corrente. */
@FunctionalInterface
public interface EstimateReservationResultPort {
    enum Outcome { APPLIED, DUPLICATE, IGNORED }

    record Event(UUID eventId, String type, UUID workOrderId, UUID causationId,
            UUID sagaId, UUID correlationId, UUID estimateId, UUID reservationId,
            String code, String message) {
        public Event {
            if (eventId == null || workOrderId == null || causationId == null || sagaId == null
                    || correlationId == null || estimateId == null
                    || !"parts.reserved".equals(type) && !"estimate.cancelled".equals(type)) {
                throw new IllegalArgumentException("Resultado de reserva inválido");
            }
            if ("parts.reserved".equals(type) && !estimateId.equals(reservationId)) {
                throw new IllegalArgumentException("reservationId deve corresponder ao estimateId");
            }
            if ("estimate.cancelled".equals(type)
                    && (code == null || code.isBlank() || message == null || message.isBlank())) {
                throw new IllegalArgumentException("Cancelamento exige code e message");
            }
        }
    }

    Uni<Outcome> record(Event event);
}
