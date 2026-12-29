package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import java.net.URI;
import java.util.Optional;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import br.com.fiap.postech.soat16.fase1.workorder.application.WorkOrderService;

import io.opentelemetry.api.OpenTelemetry;
import io.quarkus.logging.Log;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Uni;
import io.vertx.core.Vertx;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityRequest;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

@ApplicationScoped
public class SqsEstimateConsumer {
    private final EstimateResultDecoder decoder;
    private final EstimateResultJournal journal;
    private final WorkOrderService workOrderService;
    private final EventTracing tracing;

    @Inject
    SqsEstimateConsumer(EstimateResultDecoder decoder, EstimateResultJournal journal,
            WorkOrderService workOrderService, EventTracing tracing) {
        this.decoder = decoder;
        this.journal = journal;
        this.workOrderService = workOrderService;
        this.tracing = tracing;
    }

    /** Compatibility constructor for focused consumer tests of the Billing estimate results. */
    SqsEstimateConsumer(EstimateResultDecoder decoder, EstimateResultJournal journal) {
        this(decoder, journal, null, new EventTracing(OpenTelemetry.noop()));
    }

    @ConfigProperty(name = "app.events.sqs.queue-url")
    Optional<String> queueUrl;
    @ConfigProperty(name = "app.events.sqs.endpoint")
    Optional<String> endpoint;
    @ConfigProperty(name = "app.events.aws.region", defaultValue = "us-east-1")
    String region;
    volatile SqsAsyncClient client;

    @Scheduled(every = "${app.events.sqs.interval:5s}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    Uni<Void> poll() {
        if (queueUrl.isEmpty() || queueUrl.get().isBlank()) {
            return Uni.createFrom().voidItem();
        }
        return receive().onFailure().invoke(error -> Log.error("Falha ao consumir resultado de orçamento", error))
                .onFailure().recoverWithNull().replaceWithVoid();
    }

    public Uni<Void> receive() {
        String queue = queueUrl.orElseThrow();
        var context = Vertx.currentContext();
        var request = ReceiveMessageRequest.builder().queueUrl(queue).maxNumberOfMessages(1)
                .waitTimeSeconds(1).messageAttributeNames("All")
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT).build();
        return Uni.createFrom().completionStage(() -> client().receiveMessage(request))
                .emitOn(task -> context.runOnContext(ignored -> task.run()))
                .flatMap(response -> {
                    if (response.messages().isEmpty()) {
                        return Uni.createFrom().voidItem();
                    }
                    var message = response.messages().getFirst();
                    var traceparent = message.messageAttributes().get("traceparent");
                    var span = tracing.startConsumer(message.body(),
                            traceparent == null ? null : traceparent.stringValue());
                    return Uni.createFrom().deferred(() -> handle(message.body()).replaceWithVoid())
                            .onTermination().invoke((ignored, failure, cancelled) ->
                                    tracing.end(span, message.body(), failure))
                            .chain(() -> Uni.createFrom().completionStage(() -> client().deleteMessage(
                                    DeleteMessageRequest.builder().queueUrl(queue)
                                            .receiptHandle(message.receiptHandle()).build())))
                            .replaceWithVoid()
                            .onFailure().call(error -> retry(queue, message, error))
                            .onFailure().invoke(error -> Log.error("Falha ao programar nova entrega da mensagem", error))
                            .onFailure().recoverWithNull().replaceWithVoid();
                });
    }

    private Uni<?> handle(String body) {
        if (decoder.isExecutionCompleted(body)) {
            return workOrderService.applyExecutionCompleted(decoder.decodeExecutionCompleted(body));
        }
        if (decoder.isExecutionFailed(body)) {
            return workOrderService.applyReservationResult(decoder.decodeReservationResult(body));
        }
        if (decoder.isPaymentEvent(body)) {
            return workOrderService.applyPaymentEvent(decoder.decodePaymentEvent(body));
        }
        if (decoder.isReservationResult(body)) {
            return workOrderService.applyReservationResult(decoder.decodeReservationResult(body));
        }
        return journal.record(decoder.decode(body));
    }

    private Uni<Void> retry(String queue, software.amazon.awssdk.services.sqs.model.Message message, Throwable error) {
        String receiveCount = message.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT);
        int delay = SqsRetryPolicy.visibilitySeconds(receiveCount);
        if (receiveCount != null && receiveCount.matches("[0-9]+") && Integer.parseInt(receiveCount) >= 5) {
            Log.errorf(error, "OS SQS event reached the redrive threshold; preserving it for the configured DLQ");
        } else {
            Log.errorf(error, "OS SQS event failed; retry scheduled in %d seconds", delay);
        }
        return Uni.createFrom().completionStage(() -> client().changeMessageVisibility(
                ChangeMessageVisibilityRequest.builder().queueUrl(queue).receiptHandle(message.receiptHandle())
                        .visibilityTimeout(delay).build())).replaceWithVoid();
    }

    private synchronized SqsAsyncClient client() {
        if (client == null) {
            var builder = SqsAsyncClient.builder().region(Region.of(region));
            endpoint.ifPresent(value -> builder.endpointOverride(URI.create(value)));
            client = builder.build();
        }
        return client;
    }

    @PreDestroy
    void close() {
        if (client != null) {
            client.close();
        }
    }
}
