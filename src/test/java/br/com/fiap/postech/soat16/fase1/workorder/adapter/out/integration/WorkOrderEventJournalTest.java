package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.hibernate.reactive.mutiny.Mutiny;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import br.com.fiap.postech.soat16.fase1.workorder.application.command.OpenWorkOrderCommand;
import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.EstimateSubmissionPort;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderPriority;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;

class WorkOrderEventJournalTest {
    private final WorkOrderEventJournal journal = new WorkOrderEventJournal(new ObjectMapper());

    @Test
    void writesOpeningAndNullableProjectionAtomicallyForAnEmptyRequest() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query insert = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(insert, insert);
        when(insert.setParameter(anyString(), any())).thenReturn(insert);
        when(insert.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        var request = new OpenWorkOrderCommand(UUID.randomUUID(), UUID.randomUUID(), "Revisao",
                WorkOrderPriority.LOW, null, List.of(), List.of());

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
            journal.recordOpening(UUID.randomUUID(), request, "customer@example.com").await().indefinitely();
        }

        verify(insert).setParameter("status", null);
        verify(insert, org.mockito.Mockito.times(2)).executeUpdate();
    }

    @Test
    void returnsNullWhenProjectionIsMissingOrDoesNotHaveAnEstimateStatus() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Object[]> query = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(Object[].class)))
                .thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(Uni.createFrom().item(List.of()),
                Uni.createFrom().item(List.<Object[]>of(new Object[]{null, null})));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
            assertNull(journal.findProgress(UUID.randomUUID()).await().indefinitely());
            assertNull(journal.findProgress(UUID.randomUUID()).await().indefinitely());
        }
    }

    @Test
    void mapsPersistedStatusAndFailureReasonToProgress() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Object[]> query = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(Object[].class)))
                .thenReturn(query);
        when(query.setParameter(anyString(), any())).thenReturn(query);
        when(query.getResultList()).thenReturn(Uni.createFrom().item(
                List.<Object[]>of(new Object[]{"FALHOU", "Peça inexistente"})));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
            var progress = journal.findProgress(UUID.randomUUID()).await().indefinitely();
            assertEquals("FALHOU", progress.status().name());
            assertEquals("Peça inexistente", progress.failureReason());
        }
    }

    @Test
    void submitsReservationFromValidatedEstimateSnapshotAndPersistsIdempotencyKey() throws Exception {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Object[]> projection = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query update = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query insert = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(Object[].class)))
                .thenReturn(projection);
        when(session.createNativeQuery(anyString())).thenReturn(update, insert);
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        UUID estimateId = UUID.randomUUID();
        UUID openingEvent = UUID.randomUUID();
        UUID saga = UUID.randomUUID();
        UUID correlation = UUID.randomUUID();
        UUID estimateCreatedEvent = UUID.randomUUID();
        String snapshot = """
                {"parts":[{"catalogItemId":"%s","quantity":3,"name":"Filtro","unitPrice":12.0}],
                 "services":[],"totalAmount":36.0}
                """.formatted(UUID.randomUUID());
        when(projection.getResultList()).thenReturn(Uni.createFrom().item(List.<Object[]>of(new Object[]{
                estimateId, snapshot, openingEvent, saga, correlation, estimateCreatedEvent, null})));
        when(update.setParameter(anyString(), any())).thenReturn(update);
        when(update.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        when(insert.setParameter(anyString(), any())).thenReturn(insert);
        when(insert.executeUpdate()).thenReturn(Uni.createFrom().item(1));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
            assertEquals(EstimateSubmissionPort.Outcome.SUBMITTED,
                    journal.submit(UUID.randomUUID()).await().indefinitely());
        }

        var payload = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(insert).setParameter(org.mockito.ArgumentMatchers.eq("payload"), payload.capture());
        JsonNode event = new ObjectMapper().readTree(payload.getValue());
        assertEquals("work-order.estimate-submission-requested", event.path("type").asText());
        assertEquals(estimateId.toString(), event.path("data").path("reservationId").asText());
        assertEquals(estimateId.toString(), event.path("data").path("estimateId").asText());
        assertEquals(estimateCreatedEvent.toString(), event.path("causationId").asText());
        assertEquals(snapshotPart(snapshot), event.path("data").path("parts").get(0).path("partId").asText());
        assertTrue(event.path("data").path("parts").get(0).path("quantity").asInt() == 3);
        verify(update).setParameter(org.mockito.ArgumentMatchers.eq("eventId"), any());
    }

    @Test
    void reportsNotReadyOrAlreadySubmittedWithoutWritingOutbox() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Object[]> projection = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<String> status = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(Object[].class)))
                .thenReturn(projection);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(String.class))).thenReturn(status);
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        when(status.setParameter(anyString(), any())).thenReturn(status);
        when(projection.getResultList()).thenReturn(Uni.createFrom().item(List.of()), Uni.createFrom().item(List.of()));
        when(status.getResultList()).thenReturn(Uni.createFrom().item(List.of()),
                Uni.createFrom().item(List.of("REQUESTED")));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
            assertEquals(EstimateSubmissionPort.Outcome.NOT_READY,
                    journal.submit(UUID.randomUUID()).await().indefinitely());
            assertEquals(EstimateSubmissionPort.Outcome.ALREADY_SUBMITTED,
                    journal.submit(UUID.randomUUID()).await().indefinitely());
        }
    }

    private static String snapshotPart(String snapshot) throws Exception {
        return new ObjectMapper().readTree(snapshot).path("parts").get(0).path("catalogItemId").asText();
    }
}
