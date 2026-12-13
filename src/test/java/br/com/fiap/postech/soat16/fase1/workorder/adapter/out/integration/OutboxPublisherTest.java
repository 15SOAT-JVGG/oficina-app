package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.hibernate.reactive.mutiny.Mutiny;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.smallrye.mutiny.Uni;
import io.vertx.core.Vertx;

class OutboxPublisherTest {
    @Test
    void returnsFalseWhenThereIsNoUnpublishedOutboxRow() {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Object[]> query = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(Object[].class)))
                .thenReturn(query);
        when(query.getResultList()).thenReturn(Uni.createFrom().item(List.of()));
        var transport = mock(OutboxTransport.class);
        var publisher = new OutboxPublisher(transport);

        try (var panache = mockStatic(Panache.class)) {
            panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
            panache.when(() -> Panache.withTransaction(any(Supplier.class))).thenAnswer(invocation -> {
                Supplier<?> transaction = invocation.getArgument(0);
                return transaction.get();
            });
            assertFalse(publisher.publishNext().await().indefinitely());
        }
    }

    @Test
    void marksRowPublishedOnlyAfterTransportCompletesAndPreservesTraceContext() throws Exception {
        Mutiny.Session session = mock(Mutiny.Session.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query<Object[]> select = mock(Mutiny.Query.class);
        @SuppressWarnings("unchecked")
        Mutiny.Query update = mock(Mutiny.Query.class);
        when(session.createNativeQuery(anyString(), org.mockito.ArgumentMatchers.eq(Object[].class)))
                .thenReturn(select);
        when(session.createNativeQuery(anyString())).thenReturn(update);
        Long sequenceId = 42L;
        UUID eventId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String traceparent = "00-0123456789abcdef0123456789abcdef-0123456789abcdef-01";
        when(select.getResultList()).thenReturn(Uni.createFrom().item(List.<Object[]>of(new Object[]{
                sequenceId, eventId, orderId, "work-order.opened", "{\"eventId\":\"x\"}", traceparent})));
        when(update.setParameter(anyString(), any())).thenReturn(update);
        when(update.executeUpdate()).thenReturn(Uni.createFrom().item(1));
        var transport = mock(OutboxTransport.class);
        when(transport.publish(any())).thenReturn(Uni.createFrom().voidItem());
        var publisher = new OutboxPublisher(transport);
        Vertx vertx = Vertx.vertx();

        try {
            var finished = new CompletableFuture<Boolean>();
            vertx.runOnContext(ignored -> {
                try (var panache = mockStatic(Panache.class)) {
                    panache.when(Panache::getSession).thenReturn(Uni.createFrom().item(session));
                    panache.when(() -> Panache.withTransaction(any(Supplier.class))).thenAnswer(invocation -> {
                        Supplier<?> transaction = invocation.getArgument(0);
                        return transaction.get();
                    });
                    publisher.publishNext().subscribe().with(finished::complete, finished::completeExceptionally);
                }
            });
            assertTrue(finished.get(5, TimeUnit.SECONDS));
        } finally {
            vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
        }

        var message = ArgumentCaptor.forClass(OutboxTransport.Message.class);
        verify(transport).publish(message.capture());
        assertTrue(message.getValue().eventId().equals(eventId));
        assertTrue(message.getValue().workOrderId().equals(orderId));
        assertTrue(message.getValue().traceparent().equals(traceparent));
        verify(update).setParameter("id", sequenceId);
        verify(update).executeUpdate();
    }

    @Test
    void disabledScheduledPublisherDoesNotTouchDatabase() {
        var transport = mock(OutboxTransport.class);
        when(transport.isConfigured()).thenReturn(false);
        var publisher = new OutboxPublisher(transport);

        publisher.scheduledPublish().await().indefinitely();

        verify(transport).isConfigured();
    }
}
