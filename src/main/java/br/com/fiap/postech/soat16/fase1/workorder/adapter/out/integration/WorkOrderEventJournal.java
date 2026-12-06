package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import java.time.Instant;
import java.util.UUID;

import jakarta.enterprise.context.ApplicationScoped;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import br.com.fiap.postech.soat16.fase1.workorder.application.command.OpenWorkOrderCommand;
import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.EstimateProgressPort;
import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.EstimateSubmissionPort;
import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.WorkOrderEventJournalPort;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.integration.EstimateProjection;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import lombok.RequiredArgsConstructor;

@ApplicationScoped
@RequiredArgsConstructor
public class WorkOrderEventJournal implements WorkOrderEventJournalPort, EstimateProgressPort, EstimateSubmissionPort {
    private final ObjectMapper objectMapper;

    @Override
    public Uni<Void> recordOpening(UUID workOrderId, OpenWorkOrderCommand request, String customerEmail) {
        UUID eventId = UUID.randomUUID();
        UUID sagaId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        String payload = openingPayload(workOrderId, request, customerEmail, eventId, sagaId, correlationId);
        String traceparent = currentTraceparent();
        return Panache.getSession().flatMap(session -> session.createNativeQuery("""
                INSERT INTO oficina_mecanica.work_order_outbox
                    (event_id, work_order_id, event_type, payload, traceparent)
                VALUES (:eventId, :workOrderId, 'work-order.opened', CAST(CAST(:payload AS text) AS jsonb), :traceparent)
                """)
                .setParameter("eventId", eventId)
                .setParameter("workOrderId", workOrderId)
                .setParameter("payload", payload)
                .setParameter("traceparent", traceparent)
                .executeUpdate()
                .flatMap(ignored -> session.createNativeQuery("""
                        INSERT INTO oficina_mecanica.work_order_estimate_projection
                            (work_order_id, opening_event_id, saga_id, correlation_id, status)
                        VALUES (:workOrderId, :eventId, :sagaId, :correlationId, :status)
                        """)
                        .setParameter("workOrderId", workOrderId)
                        .setParameter("eventId", eventId)
                        .setParameter("sagaId", sagaId)
                        .setParameter("correlationId", correlationId)
                        .setParameter("status", request.hasInitialRequest() ? "AGUARDANDO" : null)
                        .executeUpdate()))
                .replaceWithVoid();
    }

    @Override
    public Uni<Progress> findProgress(UUID workOrderId) {
        return Panache.getSession().flatMap(session -> session.createNativeQuery("""
                SELECT status, COALESCE(reservation_failure_message, failure_message)
                FROM oficina_mecanica.work_order_estimate_projection
                WHERE work_order_id = :id
                """, Object[].class).setParameter("id", workOrderId).getResultList())
                .map(rows -> {
                    if (rows.isEmpty() || rows.getFirst()[0] == null) {
                        return null;
                    }
                    Object[] row = rows.getFirst();
                    return new Progress(EstimateProjection.Status.valueOf((String) row[0]), (String) row[1]);
                });
    }

    @Override
    public Uni<EstimateSubmissionPort.Outcome> submit(UUID workOrderId) {
        return Panache.getSession().flatMap(session -> session.createNativeQuery("""
                SELECT p.estimate_id, CAST(p.estimate_data AS text), p.opening_event_id, p.saga_id,
                       p.correlation_id, p.estimate_created_event_id, p.reservation_status
                FROM oficina_mecanica.work_order_estimate_projection p
                JOIN oficina_mecanica.work_order w ON w.work_order_id = p.work_order_id
                WHERE p.work_order_id = :workOrderId AND p.status = 'CRIADO' AND w.status = 'DIAGNOSIS'
                FOR UPDATE OF p
                """, Object[].class).setParameter("workOrderId", workOrderId).getResultList()
                .flatMap(rows -> {
                    if (rows.isEmpty()) {
                        return session.createNativeQuery("""
                                SELECT reservation_status FROM oficina_mecanica.work_order_estimate_projection
                                WHERE work_order_id = :workOrderId
                                """, String.class).setParameter("workOrderId", workOrderId).getResultList()
                                .map(statuses -> !statuses.isEmpty() && statuses.getFirst() != null
                                        ? EstimateSubmissionPort.Outcome.ALREADY_SUBMITTED
                                        : EstimateSubmissionPort.Outcome.NOT_READY);
                    }
                    Object[] row = rows.getFirst();
                    if (row[6] != null) {
                        return Uni.createFrom().item(EstimateSubmissionPort.Outcome.ALREADY_SUBMITTED);
                    }
                    UUID estimateId = (UUID) row[0];
                    UUID eventId = UUID.randomUUID();
                    String payload = submissionPayload(workOrderId, estimateId, (String) row[1],
                            (UUID) row[3], (UUID) row[4],
                            row[5] == null ? (UUID) row[2] : (UUID) row[5], eventId);
                    return session.createNativeQuery("""
                            UPDATE oficina_mecanica.work_order_estimate_projection
                            SET reservation_status = 'REQUESTED', reservation_request_event_id = :eventId
                            WHERE work_order_id = :workOrderId AND reservation_status IS NULL
                            """).setParameter("workOrderId", workOrderId).setParameter("eventId", eventId).executeUpdate()
                            .flatMap(updated -> {
                                if (updated != 1) {
                                    return Uni.createFrom().item(EstimateSubmissionPort.Outcome.ALREADY_SUBMITTED);
                                }
                                return session.createNativeQuery("""
                                        INSERT INTO oficina_mecanica.work_order_outbox
                                            (event_id, work_order_id, event_type, payload, traceparent)
                                        VALUES (:eventId, :workOrderId, 'work-order.estimate-submission-requested',
                                                CAST(CAST(:payload AS text) AS jsonb), :traceparent)
                                        """)
                                        .setParameter("eventId", eventId)
                                        .setParameter("workOrderId", workOrderId)
                                        .setParameter("payload", payload)
                                        .setParameter("traceparent", currentTraceparent())
                                        .executeUpdate()
                                        .replaceWith(EstimateSubmissionPort.Outcome.SUBMITTED);
                            });
                }));
    }

    private String submissionPayload(UUID workOrderId, UUID estimateId, String estimateData,
            UUID sagaId, UUID correlationId, UUID causationId, UUID eventId) {
        try {
            var snapshot = objectMapper.readTree(estimateData);
            var event = objectMapper.createObjectNode();
            event.put("eventId", eventId.toString());
            event.put("type", "work-order.estimate-submission-requested");
            event.put("version", 1);
            event.put("sagaId", sagaId.toString());
            event.put("correlationId", correlationId.toString());
            event.put("causationId", causationId.toString());
            event.put("workOrderId", workOrderId.toString());
            event.put("occurredAt", Instant.now().toString());
            var data = event.putObject("data");
            data.put("estimateId", estimateId.toString());
            data.put("reservationId", estimateId.toString());
            var parts = data.putArray("parts");
            for (var part : snapshot.path("parts")) {
                var item = parts.addObject();
                item.put("partId", part.path("catalogItemId").asText());
                item.put("quantity", part.path("quantity").asInt());
            }
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Não foi possível serializar o pedido de reserva", exception);
        }
    }

    private String openingPayload(UUID workOrderId, OpenWorkOrderCommand request, String customerEmail, UUID eventId,
            UUID sagaId, UUID correlationId) {
        var envelope = objectMapper.createObjectNode();
        envelope.put("eventId", eventId.toString());
        envelope.put("type", "work-order.opened");
        envelope.put("version", 1);
        envelope.put("sagaId", sagaId.toString());
        envelope.put("correlationId", correlationId.toString());
        envelope.putNull("causationId");
        envelope.put("workOrderId", workOrderId.toString());
        envelope.put("occurredAt", Instant.now().toString());
        var data = objectMapper.createObjectNode();
        data.put("customerId", request.customerId().toString());
        data.put("customerEmail", customerEmail);
        data.set("services", objectMapper.valueToTree(request.services()));
        data.set("parts", objectMapper.valueToTree(request.parts()));
        envelope.set("data", data);
        try {
            return objectMapper.writeValueAsString(envelope);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Não foi possível serializar a abertura da OS", exception);
        }
    }

    private static String currentTraceparent() {
        SpanContext span = Span.current().getSpanContext();
        if (!span.isValid()) {
            return null;
        }
        return "00-" + span.getTraceId() + "-" + span.getSpanId() + "-" + span.getTraceFlags().asHex();
    }
}
