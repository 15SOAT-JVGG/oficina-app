package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;
import java.util.function.Supplier;

import org.hibernate.reactive.mutiny.Mutiny;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration.EstimateResultJournal.Event;
import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.EstimateReservationResultPort;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;

class EstimateResultJournalTest {
    private final EstimateResultJournal journal = new EstimateResultJournal();

    @Test
    void appliesCreatedEstimateOnlyForMatchingPendingProjection() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query inbox = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query projection = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(inbox, projection);
        when(inbox.setParameter(anyString(), any())).thenReturn(inbox);
        when(inbox.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        when(projection.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        Event event = createdEvent();

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            configureTransaction(panache, session);
            assertEquals(EstimateResultJournal.Outcome.APPLIED, journal.record(event).await().indefinitely());
        }
    }

    @Test
    void reportsDuplicateWithoutChangingTheProjection() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query inbox = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(inbox);
        when(inbox.setParameter(anyString(), any())).thenReturn(inbox);
        when(inbox.executeUpdate()).thenReturn(Uni.createFrom().item(0));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            configureTransaction(panache, session);
            assertEquals(EstimateResultJournal.Outcome.DUPLICATE,
                    journal.record(createdEvent()).await().indefinitely());
        }
    }

    @Test
    void ignoresOutOfOrderResultWhenProjectionAlreadyExists() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query inbox = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query projection = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Long> count = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(inbox, projection);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(Long.class))).thenReturn(count);
        when(inbox.setParameter(anyString(), any())).thenReturn(inbox);
        when(inbox.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        when(projection.executeUpdate()).thenReturn(Uni.createFrom().item(0));
        when(count.setParameter(anyString(), any())).thenReturn(count);
        when(count.getSingleResult()).thenReturn(Uni.createFrom().item(1L));
        Event event = failureEvent();

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            configureTransaction(panache, session);
            assertEquals(EstimateResultJournal.Outcome.IGNORED, journal.record(event).await().indefinitely());
        }
    }

    @Test
    void failsWhenProjectionHasNotArrivedYetSoInboxCanRollBack() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query inbox = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query projection = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Long> count = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(inbox, projection);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(Long.class))).thenReturn(count);
        when(inbox.setParameter(anyString(), any())).thenReturn(inbox);
        when(inbox.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        when(projection.executeUpdate()).thenReturn(Uni.createFrom().item(0));
        when(count.setParameter(anyString(), any())).thenReturn(count);
        when(count.getSingleResult()).thenReturn(Uni.createFrom().item(0L));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            configureTransaction(panache, session);
            assertThrows(IllegalStateException.class,
                    () -> journal.record(failureEvent()).await().indefinitely());
        }
    }

    @Test
    void rejectsMalformedEvents() {
        assertThrows(IllegalArgumentException.class,
                () -> new Event(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        UUID.randomUUID(), null, null, "", ""));
    }

    @Test
    void appliesMatchingReservationAndRequiresCausationId() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query inbox = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query projection = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(inbox, projection);
        when(inbox.setParameter(anyString(), any())).thenReturn(inbox);
        when(inbox.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        when(projection.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        UUID estimateId = UUID.randomUUID();
        UUID causationId = UUID.randomUUID();
        var event = new EstimateReservationResultPort.Event(UUID.randomUUID(), "parts.reserved",
                UUID.randomUUID(), causationId, UUID.randomUUID(), UUID.randomUUID(), estimateId,
                estimateId, null, null);

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            configureAnyTransaction(panache, session);
            assertEquals(EstimateReservationResultPort.Outcome.APPLIED,
                    journal.record(event).await().indefinitely());
        }
        var statement = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(session, org.mockito.Mockito.times(2)).createNativeQuery(statement.capture());
        assertTrue(statement.getAllValues().get(1).contains("reservation_request_event_id = :causationId"));
        verify(projection).setParameter("causationId", causationId);
    }

    @Test
    void recordsCancellationFailureWhileLeavingStatusForDiagnosis() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query inbox = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query projection = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(inbox, projection);
        when(inbox.setParameter(anyString(), any())).thenReturn(inbox);
        when(inbox.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        when(projection.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        var event = new EstimateReservationResultPort.Event(UUID.randomUUID(), "estimate.cancelled",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), null, "INSUFFICIENT_STOCK", "Estoque insuficiente");

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            configureAnyTransaction(panache, session);
            assertEquals(EstimateReservationResultPort.Outcome.APPLIED,
                    journal.record(event).await().indefinitely());
        }
        var statement = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(session, org.mockito.Mockito.times(2)).createNativeQuery(statement.capture());
        assertTrue(statement.getAllValues().get(1).contains("reservation_status = 'FAILED'"));
        verify(projection).setParameter("code", "INSUFFICIENT_STOCK");
        verify(projection).setParameter("reason", "Estoque insuficiente");
    }

    @Test
    void appliesSentEnqueuedAndReleasedDecisionEvents() {
        assertEquals(EstimateReservationResultPort.Outcome.APPLIED, recordDecisionEvent("estimate.sent-to-customer"));
        assertEquals(EstimateReservationResultPort.Outcome.APPLIED, recordDecisionEvent("execution.enqueued"));
        assertEquals(EstimateReservationResultPort.Outcome.APPLIED, recordDecisionEvent("parts.released"));
    }

    @Test
    void rejectsOutOfOrderExecutionFailureWhenProjectionAlreadyExists() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query inbox = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query projection = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(inbox, projection);
        when(inbox.setParameter(anyString(), any())).thenReturn(inbox);
        when(inbox.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        when(projection.executeUpdate()).thenReturn(Uni.createFrom().item(0));
        UUID estimateId = UUID.randomUUID();
        var event = new EstimateReservationResultPort.Event(UUID.randomUUID(), "execution.failed", UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), estimateId, null,
                "EXECUTION_FAILED", "Falha na execução");

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            configureAnyTransaction(panache, session);
            assertThrows(IllegalStateException.class, () -> journal.record(event).await().indefinitely());
        }
    }

    @Test
    void recordsExecutionCompletionAndHandlesDuplicateAndRepeatedCompletion() {
        assertEquals(EstimateReservationResultPort.Outcome.APPLIED, recordCompletion(1, 1));
        assertEquals(EstimateReservationResultPort.Outcome.DUPLICATE, recordCompletion(0, 0));
        assertEquals(EstimateReservationResultPort.Outcome.IGNORED, recordCompletion(1, 0));
        assertThrows(IllegalStateException.class, () -> recordCompletion(1, 0, 0));
    }

    @Test
    void rejectsCompletionWithoutIdsOrWithNonPositiveFinalAmount() {
        assertThrows(IllegalArgumentException.class, () -> new EstimateReservationResultPort.CompletionEvent(
                null, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null));
        assertThrows(IllegalArgumentException.class, () -> new EstimateReservationResultPort.CompletionEvent(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), java.math.BigDecimal.ZERO));
    }

    private EstimateReservationResultPort.Outcome recordCompletion(int inserted, int updated) {
        return recordCompletion(inserted, updated, 1);
    }

    private EstimateReservationResultPort.Outcome recordCompletion(int inserted, int updated, long projectionCount) {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query inbox = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query projection = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Long> count = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(inbox, projection);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(Long.class))).thenReturn(count);
        when(inbox.setParameter(anyString(), any())).thenReturn(inbox);
        when(inbox.executeUpdate()).thenReturn(Uni.createFrom().item(inserted));
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        when(projection.executeUpdate()).thenReturn(Uni.createFrom().item(updated));
        when(count.setParameter(anyString(), any())).thenReturn(count);
        when(count.getSingleResult()).thenReturn(Uni.createFrom().item(projectionCount));
        var event = new EstimateReservationResultPort.CompletionEvent(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null);
        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            configureAnyTransaction(panache, session);
            return journal.recordCompletion(event).await().indefinitely();
        }
    }

    private EstimateReservationResultPort.Outcome recordDecisionEvent(String type) {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query inbox = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query projection = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(inbox, projection);
        when(inbox.setParameter(anyString(), any())).thenReturn(inbox);
        when(inbox.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        when(projection.setParameter(anyString(), any())).thenReturn(projection);
        when(projection.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        UUID estimateId = UUID.randomUUID();
        var event = new EstimateReservationResultPort.Event(UUID.randomUUID(), type, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), estimateId,
                "estimate.sent-to-customer".equals(type) ? null : estimateId,
                null, "parts.released".equals(type) ? "CUSTOMER_REJECTION" : null);

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            configureAnyTransaction(panache, session);
            return journal.record(event).await().indefinitely();
        }
    }

    private static void configureTransaction(MockedStatic<Panache> panache, Mutiny.Session session) {
        panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
        panache.when(() -> Panache.withTransaction(any(Supplier.class))).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Supplier<Uni<EstimateResultJournal.Outcome>> work = invocation.getArgument(0);
            return work.get();
        });
    }

    private static void configureAnyTransaction(MockedStatic<Panache> panache, Mutiny.Session session) {
        panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
        panache.when(() -> Panache.withTransaction(any(Supplier.class))).thenAnswer(invocation -> {
            Supplier<?> work = invocation.getArgument(0);
            return work.get();
        });
    }

    private static Event createdEvent() {
        return new Event(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), "{}", null, null);
    }

    private static Event failureEvent() {
        return new Event(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), null, null, "PART_NOT_FOUND", "Item not found");
    }
}
