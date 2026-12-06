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
                    String update = "parts.reserved".equals(event.type())
                            ? "reservation_status = 'RESERVED', reservation_failure_code = NULL, "
                                    + "reservation_failure_message = NULL"
                            : "reservation_status = 'FAILED', reservation_failure_code = :code, "
                                    + "reservation_failure_message = :message";
                    var query = session.createNativeQuery("UPDATE oficina_mecanica.work_order_estimate_projection SET "
                            + update + " WHERE work_order_id = :workOrderId AND estimate_id = :estimateId "
                            + "AND saga_id = :sagaId AND correlation_id = :correlationId "
                            + "AND reservation_status = 'REQUESTED'"
                            + ("parts.reserved".equals(event.type())
                                    ? " AND reservation_request_event_id = :causationId" : ""));
                    query.setParameter("workOrderId", event.workOrderId())
                            .setParameter("estimateId", event.estimateId())
                            .setParameter("sagaId", event.sagaId())
                            .setParameter("correlationId", event.correlationId());
                    if (!"parts.reserved".equals(event.type())) {
                        query.setParameter("code", event.code()).setParameter("message", event.message());
                    } else {
                        query.setParameter("causationId", event.causationId());
                    }
                    return query.executeUpdate().map(updated -> updated == 1
                            ? EstimateReservationResultPort.Outcome.APPLIED
                            : EstimateReservationResultPort.Outcome.IGNORED);
                })));
    }
}
