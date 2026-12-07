package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import java.net.URI;
import java.util.Optional;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import br.com.fiap.postech.soat16.fase1.workorder.application.WorkOrderService;

import io.quarkus.logging.Log;
import io.quarkus.scheduler.Scheduled;
import io.smallrye.mutiny.Uni;
import io.vertx.core.Vertx;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsAsyncClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

@ApplicationScoped
public class SqsEstimateConsumer {
    private final EstimateResultDecoder decoder;
    private final EstimateResultJournal journal;
    private final WorkOrderService workOrderService;

    @Inject
    SqsEstimateConsumer(EstimateResultDecoder decoder, EstimateResultJournal journal,
            WorkOrderService workOrderService) {
        this.decoder = decoder;
        this.journal = journal;
        this.workOrderService = workOrderService;
    }

    /** Compatibility constructor for focused consumer tests of the Billing estimate results. */
    SqsEstimateConsumer(EstimateResultDecoder decoder, EstimateResultJournal journal) {
        this(decoder, journal, null);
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
                .waitTimeSeconds(1).messageAttributeNames("All").build();
        return Uni.createFrom().completionStage(() -> client().receiveMessage(request))
                .emitOn(task -> context.runOnContext(ignored -> task.run()))
                .flatMap(response -> {
                    if (response.messages().isEmpty()) {
                        return Uni.createFrom().voidItem();
                    }
                    var message = response.messages().getFirst();
                    Uni<?> handled;
                    if (decoder.isExecutionCompleted(message.body())) {
                        handled = workOrderService.applyExecutionCompleted(
                                decoder.decodeExecutionCompleted(message.body()));
                    } else if (decoder.isPaymentEvent(message.body())) {
                        handled = workOrderService.applyPaymentEvent(decoder.decodePaymentEvent(message.body()));
                    } else if (decoder.isReservationResult(message.body())) {
                        handled = workOrderService.applyReservationResult(decoder.decodeReservationResult(message.body()));
                    } else {
                        handled = journal.record(decoder.decode(message.body()));
                    }
                    return handled
                            .chain(() -> Uni.createFrom().completionStage(() -> client().deleteMessage(
                                    DeleteMessageRequest.builder().queueUrl(queue)
                                            .receiptHandle(message.receiptHandle()).build())))
                            .replaceWithVoid();
                });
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
