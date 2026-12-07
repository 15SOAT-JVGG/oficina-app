package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import io.quarkiverse.cucumber.ScenarioScope;
import software.amazon.awssdk.services.sqs.SqsClient;

@ScenarioScope
public class WorkOrderBddContext {
    public SqsClient sqs;
    public String queueUrl;
    public String token;
    public UUID customerId;
    public UUID vehicleId;
    public UUID partId;
    public UUID workOrderId;
    public UUID estimateId;
    public UUID openingEventId;
    public UUID sagaId;
    public UUID correlationId;
    public UUID reservedEventId;
    public UUID approvalEventId;
    public UUID executionEventId;
    public UUID completionEventId;
    public UUID resultEventId;
    public JsonNode openingEvent;
    public ObjectNode estimateCreated;
    public boolean scenarioPrepared;
    public String resultingStatus;
    public long inboxEventCount;
}
