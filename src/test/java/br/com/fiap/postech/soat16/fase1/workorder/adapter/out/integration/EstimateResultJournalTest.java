package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.util.UUID;
import java.util.function.Supplier;

import org.hibernate.reactive.mutiny.Mutiny;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.EstimateReservationResultPort;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;

class EstimateResultJournalTest {
    @Test
    void appliesSentEnqueuedAndReleasedDecisionEvents() {
        assertEquals(EstimateReservationResultPort.Outcome.APPLIED, record(event("estimate.sent-to-customer")));
        assertEquals(EstimateReservationResultPort.Outcome.APPLIED, record(event("execution.enqueued")));
        assertEquals(EstimateReservationResultPort.Outcome.APPLIED, record(event("parts.released")));
    }

    private EstimateReservationResultPort.Outcome record(EstimateReservationResultPort.Event event) {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Object> insert = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Object> update = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString())).thenReturn(insert, update);
        when(insert.setParameter(anyString(), any())).thenReturn(insert);
        when(insert.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        when(update.setParameter(anyString(), any())).thenReturn(update);
        when(update.executeUpdate()).thenReturn(Uni.createFrom().item(1));

        try (MockedStatic<Panache> panache = mockStatic(Panache.class)) {
            panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
            panache.when(() -> Panache.withTransaction(org.mockito.ArgumentMatchers
                    .<Supplier<Uni<EstimateReservationResultPort.Outcome>>>any()))
                    .thenAnswer(invocation -> {
                        Supplier<Uni<EstimateReservationResultPort.Outcome>> action = invocation.getArgument(0);
                        return action.get();
                    });
            return new EstimateResultJournal().record(event).await().indefinitely();
        }
    }

    private EstimateReservationResultPort.Event event(String type) {
        UUID estimateId = UUID.randomUUID();
        return new EstimateReservationResultPort.Event(UUID.randomUUID(), type, UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), estimateId,
                "estimate.sent-to-customer".equals(type) ? null : estimateId,
                null, "parts.released".equals(type) ? "CUSTOMER_REJECTION" : null);
    }
}
