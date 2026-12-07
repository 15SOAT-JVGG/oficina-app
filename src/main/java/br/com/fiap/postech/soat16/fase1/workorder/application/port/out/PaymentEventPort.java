package br.com.fiap.postech.soat16.fase1.workorder.application.port.out;

import java.math.BigDecimal;
import java.util.UUID;

import io.smallrye.mutiny.Uni;

@FunctionalInterface
public interface PaymentEventPort {
    enum Outcome { APPLIED, DUPLICATE }

    record Event(UUID eventId, String type, UUID workOrderId, UUID causationId, UUID sagaId, UUID correlationId,
            UUID estimateId, UUID chargeId, BigDecimal amount, String currency) { }

    Uni<Outcome> record(Event event);
}
