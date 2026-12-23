package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import java.util.Objects;

import jakarta.enterprise.context.ApplicationScoped;

import org.hibernate.reactive.mutiny.Mutiny;

import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.PaymentEventPort;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.PaymentStatus;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;

/** Inbox e projeção da cobrança são atualizadas na mesma transação. */
@ApplicationScoped
public class PaymentEventJournal implements PaymentEventPort {

    @Override
    public Uni<Outcome> record(Event event) {
        Objects.requireNonNull(event);
        return Panache.withTransaction(() -> Panache.getSession().flatMap(session -> session.createNativeQuery("""
                INSERT INTO oficina_mecanica.work_order_inbox(event_id, work_order_id, event_type)
                VALUES (:eventId, :workOrderId, :eventType) ON CONFLICT (event_id) DO NOTHING
                """)
                .setParameter("eventId", event.eventId())
                .setParameter("workOrderId", event.workOrderId())
                .setParameter("eventType", event.type())
                .executeUpdate()
                .flatMap(inserted -> inserted == 0 ? Uni.createFrom().item(Outcome.DUPLICATE)
                        : apply(session, event))));
    }

    private Uni<Outcome> apply(Mutiny.Session session, Event event) {
        return switch (event.type()) {
            case "billing.charge-issued" -> recordCharge(session, event);
            case "payment.confirmed" -> settlePayment(session, event, PaymentStatus.CONFIRMED);
            case "payment.declined" -> settlePayment(session, event, PaymentStatus.DECLINED);
            default -> Uni.createFrom().failure(new IllegalArgumentException(
                    "Unsupported payment event: " + event.type()));
        };
    }

    private Uni<Outcome> recordCharge(Mutiny.Session session, Event event) {
        return session.createNativeQuery("""
                UPDATE oficina_mecanica.work_order_payment_projection p
                SET charge_id = :chargeId, charge_issued_event_id = :eventId,
                    charge_amount = :amount, charge_currency = :currency
                FROM oficina_mecanica.work_order w
                WHERE p.work_order_id = :workOrderId AND w.work_order_id = p.work_order_id
                    AND w.status = 'COMPLETED' AND w.cancelled_at IS NULL
                    AND p.payment_status = 'PENDING' AND w.final_value = :amount AND p.charge_id IS NULL
                    AND EXISTS (SELECT 1 FROM oficina_mecanica.work_order_inbox i
                        WHERE i.event_id = :causationId AND i.work_order_id = w.work_order_id
                          AND i.event_type = 'execution.completed')
                    AND EXISTS (SELECT 1 FROM oficina_mecanica.work_order_estimate_projection p
                        WHERE p.work_order_id = w.work_order_id AND p.status = 'CRIADO'
                          AND p.estimate_id = :estimateId AND p.saga_id = :sagaId
                          AND p.correlation_id = :correlationId)
                """)
                .setParameter("chargeId", event.chargeId()).setParameter("eventId", event.eventId())
                .setParameter("amount", event.amount()).setParameter("currency", event.currency())
                .setParameter("causationId", event.causationId())
                .setParameter("workOrderId", event.workOrderId()).setParameter("estimateId", event.estimateId())
                .setParameter("sagaId", event.sagaId()).setParameter("correlationId", event.correlationId())
                .executeUpdate().flatMap(updated -> updated == 1 ? Uni.createFrom().item(Outcome.APPLIED)
                        : session.createNativeQuery("""
                                SELECT count(*) FROM oficina_mecanica.work_order w
                                JOIN oficina_mecanica.work_order_payment_projection pp USING (work_order_id)
                                JOIN oficina_mecanica.work_order_estimate_projection p USING (work_order_id)
                                WHERE w.work_order_id = :workOrderId AND pp.charge_id = :chargeId
                                  AND pp.charge_amount = :amount AND pp.charge_currency = :currency
                                  AND w.status = 'COMPLETED' AND w.cancelled_at IS NULL
                                  AND pp.payment_status = 'PENDING' AND p.estimate_id = :estimateId
                                  AND p.saga_id = :sagaId AND p.correlation_id = :correlationId
                                """, Long.class)
                                .setParameter("workOrderId", event.workOrderId()).setParameter("chargeId", event.chargeId())
                                .setParameter("amount", event.amount()).setParameter("currency", event.currency())
                                .setParameter("estimateId", event.estimateId()).setParameter("sagaId", event.sagaId())
                                .setParameter("correlationId", event.correlationId()).getSingleResult()
                                .flatMap(count -> count == 1 ? Uni.createFrom().item(Outcome.APPLIED)
                                        : Uni.createFrom().failure(new IllegalStateException(
                                                "Charge event is incompatible or out of order"))));
    }

    private Uni<Outcome> settlePayment(Mutiny.Session session, Event event, PaymentStatus outcome) {
        return bindSettlement(session.createNativeQuery("""
                UPDATE oficina_mecanica.work_order_payment_projection pp
                SET payment_status = :outcome
                FROM oficina_mecanica.work_order w
                WHERE pp.work_order_id = :workOrderId AND w.work_order_id = pp.work_order_id
                    AND w.status = 'COMPLETED' AND w.cancelled_at IS NULL
                    AND pp.payment_status = 'PENDING' AND pp.charge_id = :chargeId
                    AND pp.charge_issued_event_id = :causationId
                    AND pp.charge_amount = :amount AND pp.charge_currency = :currency
                    AND EXISTS (SELECT 1 FROM oficina_mecanica.work_order_estimate_projection p
                        WHERE p.work_order_id = w.work_order_id AND p.status = 'CRIADO'
                          AND p.estimate_id = :estimateId AND p.saga_id = :sagaId
                          AND p.correlation_id = :correlationId)
                """), event, outcome)
                .executeUpdate().flatMap(updated -> updated == 1 ? Uni.createFrom().item(Outcome.APPLIED)
                        : bindSettlement(session.createNativeQuery("""
                                SELECT count(*) FROM oficina_mecanica.work_order w
                                JOIN oficina_mecanica.work_order_payment_projection pp USING (work_order_id)
                                JOIN oficina_mecanica.work_order_estimate_projection p USING (work_order_id)
                                WHERE w.work_order_id = :workOrderId AND pp.payment_status = :outcome
                                  AND pp.charge_id = :chargeId AND pp.charge_issued_event_id = :causationId
                                  AND pp.charge_amount = :amount AND pp.charge_currency = :currency
                                  AND p.estimate_id = :estimateId AND p.saga_id = :sagaId
                                  AND p.correlation_id = :correlationId
                                """, Long.class), event, outcome)
                                .getSingleResult().flatMap(count -> count == 1 ? Uni.createFrom().item(Outcome.APPLIED)
                                        : Uni.createFrom().failure(new IllegalStateException(
                                                "Payment result is incompatible or out of order"))));
    }

    private static <Q extends Mutiny.AbstractQuery> Q bindSettlement(Q query, Event event, PaymentStatus outcome) {
        query.setParameter("outcome", outcome.name())
                .setParameter("workOrderId", event.workOrderId()).setParameter("chargeId", event.chargeId())
                .setParameter("causationId", event.causationId()).setParameter("amount", event.amount())
                .setParameter("currency", event.currency()).setParameter("estimateId", event.estimateId())
                .setParameter("sagaId", event.sagaId()).setParameter("correlationId", event.correlationId());
        return query;
    }
}
