package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import java.util.Objects;
import java.util.UUID;

import jakarta.enterprise.context.ApplicationScoped;

import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.EstimateReservationResultPort;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;

/** Inbox e atualização condicional compartilham a mesma transação PostgreSQL. */
@ApplicationScoped
public class EstimateResultJournal implements EstimateReservationResultPort {
    public enum Outcome { APPLIED, DUPLICATE, IGNORED }

    public record Event(UUID eventId, UUID workOrderId, UUID openingEventId, UUID sagaId,
            UUID correlationId, UUID estimateId, String estimateData, String failureCode, String failureMessage) {
        public Event {
            Objects.requireNonNull(eventId);
            Objects.requireNonNull(workOrderId);
            Objects.requireNonNull(openingEventId);
            Objects.requireNonNull(sagaId);
            Objects.requireNonNull(correlationId);
            boolean created = estimateId != null && estimateData != null && !estimateData.isBlank()
                    && failureCode == null && failureMessage == null;
            boolean failed = estimateId == null && estimateData == null && failureCode != null && !failureCode.isBlank()
                    && failureMessage != null && !failureMessage.isBlank();
            if (!created && !failed) {
                throw new IllegalArgumentException("Resultado de orçamento inválido");
            }
        }

        boolean isCreated() {
            return estimateId != null;
        }
    }

    /** Retorna apenas depois do commit; erros mantêm a mensagem apta a ser reentregue. */
    public Uni<Outcome> record(Event event) {
        return Panache.withTransaction(() -> insertAndApply(event));
    }

    private Uni<Outcome> insertAndApply(Event event) {
        return Panache.getSession().flatMap(session -> session.createNativeQuery("""
                INSERT INTO oficina_mecanica.work_order_inbox(event_id, work_order_id, event_type)
                VALUES (:eventId, :workOrderId, :eventType) ON CONFLICT (event_id) DO NOTHING
                """)
                .setParameter("eventId", event.eventId())
                .setParameter("workOrderId", event.workOrderId())
                .setParameter("eventType", event.isCreated() ? "estimate.created" : "estimate.creation-failed")
                .executeUpdate()
                .flatMap(inserted -> {
                    if (inserted == 0) {
                        return Uni.createFrom().item(Outcome.DUPLICATE);
                    }
                    String update = event.isCreated()
                            ? "status = 'CRIADO', estimate_id = :estimateId, "
                                    + "estimate_data = CAST(CAST(:estimateData AS text) AS jsonb), "
                                    + "estimate_created_event_id = :estimateCreatedEventId"
                            : "status = 'FALHOU', failure_code = :failureCode, failure_message = :failureMessage";
                    var query = session.createNativeQuery("UPDATE oficina_mecanica.work_order_estimate_projection SET "
                            + update + " WHERE work_order_id = :workOrderId AND opening_event_id = :openingEventId"
                            + " AND saga_id = :sagaId AND correlation_id = :correlationId AND status = 'AGUARDANDO'");
                    query.setParameter("workOrderId", event.workOrderId())
                            .setParameter("openingEventId", event.openingEventId())
                            .setParameter("sagaId", event.sagaId())
                            .setParameter("correlationId", event.correlationId());
                    if (event.isCreated()) {
                        query.setParameter("estimateId", event.estimateId())
                                .setParameter("estimateData", event.estimateData())
                                .setParameter("estimateCreatedEventId", event.eventId());
                    } else {
                        query.setParameter("failureCode", event.failureCode()).setParameter("failureMessage", event.failureMessage());
                    }
                    return query.executeUpdate().flatMap(updated -> {
                        if (updated == 1) {
                            return Uni.createFrom().item(Outcome.APPLIED);
                        }
                        return session.createNativeQuery("""
                                SELECT count(*) FROM oficina_mecanica.work_order_estimate_projection
                                WHERE work_order_id = :workOrderId
                                """, Long.class).setParameter("workOrderId", event.workOrderId()).getSingleResult()
                                .map(count -> {
                                    if (count == 0) {
                                        throw new IllegalStateException("Projeção da OS ainda não existe");
                                    }
                                    return Outcome.IGNORED;
                                });
                    });
                }));
    }

    @Override
    public Uni<EstimateReservationResultPort.Outcome> recordCompletion(
            EstimateReservationResultPort.CompletionEvent event) {
        return Panache.withTransaction(() -> Panache.getSession().flatMap(session -> session.createNativeQuery("""
                INSERT INTO oficina_mecanica.work_order_inbox(event_id, work_order_id, event_type)
                VALUES (:eventId, :workOrderId, 'execution.completed') ON CONFLICT (event_id) DO NOTHING
                """)
                .setParameter("eventId", event.eventId())
                .setParameter("workOrderId", event.workOrderId())
                .executeUpdate()
                .flatMap(inserted -> {
                    if (inserted == 0) {
                        return Uni.createFrom().item(EstimateReservationResultPort.Outcome.DUPLICATE);
                    }
                    var query = session.createNativeQuery("""
                            UPDATE oficina_mecanica.work_order_estimate_projection p
                            SET execution_event_id = :eventId
                            WHERE work_order_id = :workOrderId AND estimate_id = :estimateId
                              AND saga_id = :sagaId AND correlation_id = :correlationId
                              AND decision_status = 'ENQUEUED'
                              AND NOT EXISTS (SELECT 1 FROM oficina_mecanica.work_order_inbox i
                                  WHERE i.work_order_id = :workOrderId AND i.event_type = 'execution.completed'
                                    AND i.event_id <> :eventId)
                            """)
                            .setParameter("eventId", event.eventId())
                            .setParameter("workOrderId", event.workOrderId())
                            .setParameter("estimateId", event.estimateId())
                            .setParameter("sagaId", event.sagaId())
                            .setParameter("correlationId", event.correlationId());
                    return query.executeUpdate().flatMap(updated -> {
                        if (updated == 1) {
                            return Uni.createFrom().item(EstimateReservationResultPort.Outcome.APPLIED);
                        }
                        return session.createNativeQuery("""
                                SELECT count(*) FROM oficina_mecanica.work_order_estimate_projection
                                WHERE work_order_id = :workOrderId
                                """, Long.class).setParameter("workOrderId", event.workOrderId()).getSingleResult()
                                .flatMap(count -> count == 0
                                        ? Uni.createFrom().failure(new IllegalStateException(
                                                "Projeção da OS ainda não existe"))
                                        : Uni.createFrom().item(EstimateReservationResultPort.Outcome.IGNORED));
                    });
                })));
    }

    @Override
    public Uni<EstimateReservationResultPort.Outcome> record(EstimateReservationResultPort.Event event) {
        return Panache.withTransaction(() -> Panache.getSession().flatMap(session -> session.createNativeQuery("""
                INSERT INTO oficina_mecanica.work_order_inbox(event_id, work_order_id, event_type)
                VALUES (:eventId, :workOrderId, :eventType) ON CONFLICT (event_id) DO NOTHING
                """)
                .setParameter("eventId", event.eventId())
                .setParameter("workOrderId", event.workOrderId())
                .setParameter("eventType", event.type())
                .executeUpdate()
                .flatMap(inserted -> {
                    if (inserted == 0) {
                        return Uni.createFrom().item(EstimateReservationResultPort.Outcome.DUPLICATE);
                    }
                    String update = switch (event.type()) {
                        case "parts.reserved" -> "reservation_status = 'RESERVED', reservation_event_id = :eventId, "
                                + "reservation_failure_code = NULL, reservation_failure_message = NULL";
                        case "estimate.cancelled" -> "reservation_status = 'FAILED', reservation_failure_code = :code, "
                                + "reservation_failure_message = :reason";
                        case "estimate.sent-to-customer" -> "decision_status = 'SENT', decision_event_id = :eventId";
                        case "execution.enqueued" -> "decision_status = 'ENQUEUED', execution_event_id = :eventId";
                        case "parts.released" -> "decision_status = 'RELEASED', execution_event_id = :eventId";
                        case "execution.failed" -> "decision_status = 'MANUAL_REVIEW', execution_event_id = :eventId";
                        default -> throw new IllegalArgumentException("Tipo de evento desconhecido");
                    };
                    var query = session.createNativeQuery("UPDATE oficina_mecanica.work_order_estimate_projection SET "
                            + update + " WHERE work_order_id = :workOrderId AND estimate_id = :estimateId "
                            + "AND saga_id = :sagaId AND correlation_id = :correlationId "
                            + switch (event.type()) {
                                case "parts.reserved" -> "AND reservation_status = 'REQUESTED' "
                                        + "AND reservation_request_event_id = :causationId";
                                case "estimate.cancelled" -> "AND reservation_status = 'REQUESTED' "
                                        + "AND reservation_request_event_id = :causationId";
                                case "estimate.sent-to-customer" -> "AND reservation_status = 'RESERVED' "
                                        + "AND reservation_event_id = :causationId AND decision_status IS NULL";
                                case "execution.enqueued", "parts.released" -> "AND reservation_status = 'RESERVED' "
                                        + "AND decision_status = 'SENT'";
                                case "execution.failed" -> "AND decision_status = 'ENQUEUED' "
                                        + "AND execution_event_id = :causationId";
                                default -> throw new IllegalArgumentException("Tipo de evento desconhecido");
                            });
                    query.setParameter("workOrderId", event.workOrderId())
                            .setParameter("estimateId", event.estimateId())
                            .setParameter("sagaId", event.sagaId())
                            .setParameter("correlationId", event.correlationId());
                    if (!"estimate.cancelled".equals(event.type())) {
                        query.setParameter("eventId", event.eventId());
                    }
                    if ("estimate.cancelled".equals(event.type())) {
                        query.setParameter("code", event.code()).setParameter("reason", event.reason());
                    }
                    if ("parts.reserved".equals(event.type()) || "estimate.cancelled".equals(event.type())
                            || "estimate.sent-to-customer".equals(event.type())
                            || "execution.failed".equals(event.type())) {
                        query.setParameter("causationId", event.causationId());
                    }
                    return query.executeUpdate().flatMap(updated -> {
                        if (updated != 1) {
                            return Uni.createFrom().failure(new IllegalStateException(
                                    "Evento fora de ordem ou incompatível com a projeção da OS"));
                        }
                        if (!"execution.failed".equals(event.type())) {
                            return Uni.createFrom().item(EstimateReservationResultPort.Outcome.APPLIED);
                        }
                        return Uni.createFrom().item(EstimateReservationResultPort.Outcome.APPLIED);
                    });
                })));
    }
}
