package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.workorder.application.WorkOrderService;
import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.EstimateReservationResultPort;
import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.PaymentEventPort;

import io.opentelemetry.api.OpenTelemetry;
import io.smallrye.mutiny.Uni;
import io.vertx.core.Vertx;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityRequest;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityResponse;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.DeleteMessageResponse;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageResponse;

class SqsEstimateConsumerTest {
    @Test
    void deletesOnlyAfterJournalCompletes() throws Exception {
        var decoder = mock(EstimateResultDecoder.class);
        var journal = mock(EstimateResultJournal.class);
        var client = mock(SqsAsyncClient.class);
        var consumer = new SqsEstimateConsumer(decoder, journal);
        consumer.queueUrl = Optional.of("http://localhost/queue");
        consumer.client = client;
        var event = new EstimateResultJournal.Event(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), null, null, "ERROR", "reason");
        when(client.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(CompletableFuture.completedFuture(
                ReceiveMessageResponse.builder().messages(Message.builder().body("payload").receiptHandle("receipt").build()).build()));
        when(decoder.decode("payload")).thenReturn(event);
        var commit = new CompletableFuture<EstimateResultJournal.Outcome>();
        when(journal.record(event)).thenReturn(Uni.createFrom().completionStage(commit));
        when(client.deleteMessage(any(DeleteMessageRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(DeleteMessageResponse.builder().build()));
        Vertx vertx = Vertx.vertx();
        try {
            var finished = new CompletableFuture<Void>();
            vertx.runOnContext(ignored -> consumer.receive().subscribe().with(finished::complete, finished::completeExceptionally));
            for (int i = 0; i < 100 && !commit.isDone(); i++) {
                if (org.mockito.Mockito.mockingDetails(journal).getInvocations().size() > 0) {
                    break;
                }
                Thread.sleep(10);
            }
            verify(client, never()).deleteMessage(any(DeleteMessageRequest.class));
            assertFalse(finished.isDone());
            commit.complete(EstimateResultJournal.Outcome.APPLIED);
            finished.get(5, TimeUnit.SECONDS);
            verify(client).deleteMessage(any(DeleteMessageRequest.class));
        } finally {
            vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
        }
        consumer.close();
        verify(client).close();
    }

    @Test
    void preservesMessageWhenProcessingFails() throws Exception {
        var decoder = mock(EstimateResultDecoder.class);
        var client = mock(SqsAsyncClient.class);
        var consumer = new SqsEstimateConsumer(decoder, mock(EstimateResultJournal.class));
        consumer.queueUrl = Optional.of("http://localhost/queue");
        consumer.client = client;
        when(client.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(CompletableFuture.completedFuture(
                ReceiveMessageResponse.builder().messages(Message.builder().body("bad").receiptHandle("receipt")
                        .attributes(java.util.Map.of(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, "5")).build()).build()));
        when(decoder.decode("bad")).thenThrow(new IllegalArgumentException("invalid"));
        when(client.changeMessageVisibility(any(ChangeMessageVisibilityRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(ChangeMessageVisibilityResponse.builder().build()));
        Vertx vertx = Vertx.vertx();
        try {
            var finished = new CompletableFuture<Void>();
            vertx.runOnContext(ignored -> consumer.receive().subscribe().with(finished::complete, finished::completeExceptionally));
            finished.get(5, TimeUnit.SECONDS);
            verify(client, never()).deleteMessage(any(DeleteMessageRequest.class));
            var retry = org.mockito.ArgumentCaptor.forClass(ChangeMessageVisibilityRequest.class);
            verify(client).changeMessageVisibility(retry.capture());
            org.junit.jupiter.api.Assertions.assertEquals(32, retry.getValue().visibilityTimeout());
        } finally {
            vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void disabledConsumerDoesNotPoll() {
        var consumer = new SqsEstimateConsumer(mock(EstimateResultDecoder.class), mock(EstimateResultJournal.class));
        consumer.queueUrl = Optional.empty();
        consumer.poll().await().indefinitely();
    }

    @Test
    void doesNotProcessOrDeleteAnythingWhenQueueIsEmpty() throws Exception {
        var client = mock(SqsAsyncClient.class);
        var journal = mock(EstimateResultJournal.class);
        var consumer = new SqsEstimateConsumer(mock(EstimateResultDecoder.class), journal);
        consumer.queueUrl = Optional.of("http://localhost/queue");
        consumer.client = client;
        when(client.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(CompletableFuture.completedFuture(
                ReceiveMessageResponse.builder().messages(java.util.List.of()).build()));
        Vertx vertx = Vertx.vertx();
        try {
            var finished = new CompletableFuture<Void>();
            vertx.runOnContext(ignored -> consumer.receive().subscribe().with(finished::complete,
                    finished::completeExceptionally));
            finished.get(5, TimeUnit.SECONDS);
            verifyNoInteractions(journal);
            verify(client, never()).deleteMessage(any(DeleteMessageRequest.class));
        } finally {
            vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
            consumer.close();
        }
    }

    @Test
    void routesReservationResultToWorkOrderServiceBeforeDeletingMessage() throws Exception {
        var decoder = mock(EstimateResultDecoder.class);
        var journal = mock(EstimateResultJournal.class);
        var workOrders = mock(WorkOrderService.class);
        var client = mock(SqsAsyncClient.class);
        var consumer = new SqsEstimateConsumer(decoder, journal, workOrders, new EventTracing(OpenTelemetry.noop()));
        consumer.queueUrl = Optional.of("http://localhost/queue");
        consumer.client = client;
        UUID estimateId = UUID.randomUUID();
        var event = new EstimateReservationResultPort.Event(UUID.randomUUID(), "parts.reserved", UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), estimateId, estimateId, null, null);
        when(client.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(CompletableFuture.completedFuture(
                ReceiveMessageResponse.builder().messages(Message.builder().body("reserved").receiptHandle("receipt").build()).build()));
        when(decoder.isReservationResult("reserved")).thenReturn(true);
        when(decoder.decodeReservationResult("reserved")).thenReturn(event);
        when(workOrders.applyReservationResult(event)).thenReturn(Uni.createFrom().item(EstimateReservationResultPort.Outcome.APPLIED));
        when(client.deleteMessage(any(DeleteMessageRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(DeleteMessageResponse.builder().build()));
        Vertx vertx = Vertx.vertx();
        try {
            var finished = new CompletableFuture<Void>();
            vertx.runOnContext(ignored -> consumer.receive().subscribe().with(finished::complete, finished::completeExceptionally));
            finished.get(5, TimeUnit.SECONDS);
            verify(workOrders).applyReservationResult(event);
            verifyNoInteractions(journal);
            verify(client).deleteMessage(any(DeleteMessageRequest.class));
        } finally {
            vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
            consumer.close();
        }
    }

    @Test
    void routesExecutionCompletionToWorkOrderServiceBeforeDeletingMessage() throws Exception {
        var decoder = mock(EstimateResultDecoder.class);
        var journal = mock(EstimateResultJournal.class);
        var workOrders = mock(WorkOrderService.class);
        var client = mock(SqsAsyncClient.class);
        var consumer = new SqsEstimateConsumer(decoder, journal, workOrders, new EventTracing(OpenTelemetry.noop()));
        consumer.queueUrl = Optional.of("http://localhost/queue");
        consumer.client = client;
        var event = new EstimateReservationResultPort.CompletionEvent(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null);
        when(client.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(CompletableFuture.completedFuture(
                ReceiveMessageResponse.builder().messages(
                        Message.builder().body("completion").receiptHandle("receipt").build()).build()));
        when(decoder.isExecutionCompleted("completion")).thenReturn(true);
        when(decoder.decodeExecutionCompleted("completion")).thenReturn(event);
        when(workOrders.applyExecutionCompleted(event))
                .thenReturn(Uni.createFrom().item(EstimateReservationResultPort.Outcome.APPLIED));
        when(client.deleteMessage(any(DeleteMessageRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(DeleteMessageResponse.builder().build()));
        Vertx vertx = Vertx.vertx();
        try {
            var finished = new CompletableFuture<Void>();
            vertx.runOnContext(ignored -> consumer.receive().subscribe().with(finished::complete,
                    finished::completeExceptionally));
            finished.get(5, TimeUnit.SECONDS);
            verify(workOrders).applyExecutionCompleted(event);
            verifyNoInteractions(journal);
            verify(client).deleteMessage(any(DeleteMessageRequest.class));
        } finally {
            vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
            consumer.close();
        }
    }

    @Test
    void routesExecutionFailureToWorkOrderServiceBeforeDeletingMessage() throws Exception {
        var decoder = mock(EstimateResultDecoder.class);
        var journal = mock(EstimateResultJournal.class);
        var workOrders = mock(WorkOrderService.class);
        var client = mock(SqsAsyncClient.class);
        var consumer = new SqsEstimateConsumer(decoder, journal, workOrders, new EventTracing(OpenTelemetry.noop()));
        consumer.queueUrl = Optional.of("http://localhost/queue");
        consumer.client = client;
        UUID estimateId = UUID.randomUUID();
        var event = new EstimateReservationResultPort.Event(UUID.randomUUID(), "execution.failed", UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), estimateId, null, "EXECUTION_FAILED", "Falha");
        when(client.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(CompletableFuture.completedFuture(
                ReceiveMessageResponse.builder().messages(Message.builder().body("failure").receiptHandle("receipt").build())
                        .build()));
        when(decoder.isExecutionFailed("failure")).thenReturn(true);
        when(decoder.decodeReservationResult("failure")).thenReturn(event);
        when(workOrders.applyReservationResult(event))
                .thenReturn(Uni.createFrom().item(EstimateReservationResultPort.Outcome.APPLIED));
        when(client.deleteMessage(any(DeleteMessageRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(DeleteMessageResponse.builder().build()));
        Vertx vertx = Vertx.vertx();
        try {
            var finished = new CompletableFuture<Void>();
            vertx.runOnContext(ignored -> consumer.receive().subscribe().with(finished::complete,
                    finished::completeExceptionally));
            finished.get(5, TimeUnit.SECONDS);
            verify(workOrders).applyReservationResult(event);
            verifyNoInteractions(journal);
            verify(client).deleteMessage(any(DeleteMessageRequest.class));
        } finally {
            vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
            consumer.close();
        }
    }

    @Test
    void routesPaymentEventToWorkOrderServiceBeforeDeletingMessage() throws Exception {
        var decoder = mock(EstimateResultDecoder.class);
        var journal = mock(EstimateResultJournal.class);
        var workOrders = mock(WorkOrderService.class);
        var client = mock(SqsAsyncClient.class);
        var consumer = new SqsEstimateConsumer(decoder, journal, workOrders, new EventTracing(OpenTelemetry.noop()));
        consumer.queueUrl = Optional.of("http://localhost/queue");
        consumer.client = client;
        var event = new PaymentEventPort.Event(
                UUID.randomUUID(), "payment.confirmed", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), java.math.BigDecimal.TEN, "BRL");
        when(client.receiveMessage(any(ReceiveMessageRequest.class))).thenReturn(CompletableFuture.completedFuture(
                ReceiveMessageResponse.builder().messages(Message.builder().body("payment").receiptHandle("receipt").build())
                        .build()));
        when(decoder.isPaymentEvent("payment")).thenReturn(true);
        when(decoder.decodePaymentEvent("payment")).thenReturn(event);
        when(workOrders.applyPaymentEvent(event))
                .thenReturn(Uni.createFrom().item(PaymentEventPort.Outcome.APPLIED));
        when(client.deleteMessage(any(DeleteMessageRequest.class)))
                .thenReturn(CompletableFuture.completedFuture(DeleteMessageResponse.builder().build()));
        Vertx vertx = Vertx.vertx();
        try {
            var finished = new CompletableFuture<Void>();
            vertx.runOnContext(ignored -> consumer.receive().subscribe().with(finished::complete,
                    finished::completeExceptionally));
            finished.get(5, TimeUnit.SECONDS);
            verify(workOrders).applyPaymentEvent(event);
            verifyNoInteractions(journal);
            verify(client).deleteMessage(any(DeleteMessageRequest.class));
        } finally {
            vertx.close().toCompletionStage().toCompletableFuture().get(5, TimeUnit.SECONDS);
            consumer.close();
        }
    }
}
