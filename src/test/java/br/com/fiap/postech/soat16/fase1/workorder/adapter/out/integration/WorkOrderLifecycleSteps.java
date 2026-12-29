package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import br.com.fiap.postech.soat16.fase1.customer.adapter.out.persistence.CustomerRepository;
import br.com.fiap.postech.soat16.fase1.customer.domain.model.Customer;
import br.com.fiap.postech.soat16.fase1.customer.domain.model.enums.DocumentType;
import br.com.fiap.postech.soat16.fase1.vehicle.adapter.out.persistence.VehicleRepository;
import br.com.fiap.postech.soat16.fase1.vehicle.domain.model.Vehicle;
import br.com.fiap.postech.soat16.fase1.vehicle.domain.model.enums.VehicleType;

import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.jwt.build.Jwt;
import io.smallrye.mutiny.Uni;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

@ApplicationScoped
public class WorkOrderLifecycleSteps {
    private static final String WORK_ORDERS_PATH = "/v1/work-orders";
    private static final String ESTIMATE_TOTAL = "120.00";

    @Inject CustomerRepository customers;
    @Inject VehicleRepository vehicles;
    @Inject SqsEstimateConsumer consumer;
    @Inject ObjectMapper mapper;
    @Inject WorkOrderBddContext state;
    @ConfigProperty(name = "bdd.events.endpoint")
    String endpoint;

    public void prepareScenario() {
        if (state.sqs != null) {
            state.sqs.close();
        }
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));
        state.sqs = SqsClient.builder().endpointOverride(URI.create(endpoint)).region(Region.US_EAST_1)
                .credentialsProvider(credentials).build();
        state.queueUrl = state.sqs.getQueueUrl(builder -> builder.queueName("os-events.fifo")).queueUrl();
        state.sqs.purgeQueue(builder -> builder.queueUrl(state.queueUrl));
        state.token = Jwt.issuer("oficina-api").upn("bdd-test").groups(Set.of("ADMIN"))
                .expiresIn(Duration.ofHours(1)).sign();
        state.workOrderId = null;
        state.estimateId = UUID.randomUUID();
        state.partId = UUID.randomUUID();
        state.openingEvent = null;
        state.estimateCreated = null;
        state.resultingStatus = null;
        state.inboxEventCount = 0;
        state.resultEventId = null;
        seedParticipants();
        state.scenarioPrepared = true;
    }

    @Given("uma OS recém-aberta")
    public void openWorkOrder() throws Exception {
        prepareScenario();
        var requestNode = mapper.createObjectNode().put("customerId", state.customerId.toString())
                .put("vehicleId", state.vehicleId.toString()).put("description", "Revisao do sistema de freios");
        requestNode.set("parts", mapper.createArrayNode().add(mapper.createObjectNode()
                .put("partId", state.partId.toString()).put("quantity", 1)));
        String request = requestNode.toString();
        state.workOrderId = UUID.fromString(given().auth().oauth2(state.token).contentType("application/json").body(request)
                .post(WORK_ORDERS_PATH).then().statusCode(201)
                .body("workOrder.estimateProgress", org.hamcrest.Matchers.equalTo("AGUARDANDO"))
                .extract().path("workOrder.workOrderId"));
        String openingPayload = await(() -> Panache.withSession(() -> Panache.getSession()
                .flatMap(session -> session.createNativeQuery("""
                        SELECT CAST(payload AS text) FROM oficina_mecanica.work_order_outbox
                        WHERE work_order_id = :id AND event_type = 'work-order.opened'
                        """, String.class).setParameter("id", state.workOrderId).getSingleResult())));
        state.openingEvent = mapper.readTree(openingPayload);
        state.openingEventId = UUID.fromString(state.openingEvent.path("eventId").asText());
        state.sagaId = UUID.fromString(state.openingEvent.path("sagaId").asText());
        state.correlationId = UUID.fromString(state.openingEvent.path("correlationId").asText());
    }

    @When("o Billing cria o orçamento e reserva as peças")
    public void billingCreatesEstimateAndReservesParts() throws Exception {
        createEstimate();
        submitEstimateForReservation();
        var reservationRequest = readOutbox("work-order.estimate-submission-requested");
        state.reservedEventId = UUID.randomUUID();
        var reserved = event("parts.reserved", state.reservedEventId,
                UUID.fromString(reservationRequest.path("eventId").asText()));
        reserved.putObject("data").put("estimateId", state.estimateId.toString())
                .put("reservationId", state.estimateId.toString());
        send(reserved);
        var sentToCustomer = event("estimate.sent-to-customer", UUID.randomUUID(), state.reservedEventId);
        sentToCustomer.putObject("data").put("estimateId", state.estimateId.toString())
                .put("decisionExpiresAt", Instant.now().plus(Duration.ofDays(7)).toString());
        state.approvalEventId = UUID.fromString(sentToCustomer.path("eventId").asText());
        send(sentToCustomer);
    }

    @When("o cliente aprova e a execução termina")
    public void customerApprovesAndExecutionCompletes() throws Exception {
        var enqueued = event("execution.enqueued", UUID.randomUUID(), state.approvalEventId);
        enqueued.putObject("data").put("estimateId", state.estimateId.toString())
                .put("reservationId", state.estimateId.toString());
        state.executionEventId = UUID.fromString(enqueued.path("eventId").asText());
        send(enqueued);
        state.completionEventId = UUID.randomUUID();
        var completed = event("execution.completed", state.completionEventId, state.executionEventId);
        completed.putObject("data").put("estimateId", state.estimateId.toString()).put("finalAmount", 120.00);
        send(completed);
    }

    @When("o Billing emite a cobrança e confirma o pagamento")
    public void billingIssuesChargeAndConfirmsPayment() throws Exception {
        var charge = event("billing.charge-issued", UUID.randomUUID(), state.completionEventId);
        UUID chargeId = UUID.randomUUID();
        charge.putObject("data").put("estimateId", state.estimateId.toString()).put("chargeId", chargeId.toString())
                .put("amount", 120.00).put("currency", "BRL");
        send(charge);
        var confirmed = event("payment.confirmed", UUID.randomUUID(), UUID.fromString(charge.path("eventId").asText()));
        confirmed.putObject("data").put("estimateId", state.estimateId.toString()).put("chargeId", chargeId.toString())
                .put("amount", 120.00).put("currency", "BRL");
        send(confirmed);
        given().auth().oauth2(state.token).contentType("application/json").body("{\"status\":\"DELIVERED\"}")
                .patch(WORK_ORDERS_PATH + "/" + state.workOrderId + "/status").then().statusCode(200);
    }

    @When("o Billing emite a cobrança e informa que o pagamento foi recusado")
    public void billingIssuesChargeAndReportsDeclinedPayment() throws Exception {
        var charge = event("billing.charge-issued", UUID.randomUUID(), state.completionEventId);
        UUID chargeId = UUID.randomUUID();
        charge.putObject("data").put("estimateId", state.estimateId.toString()).put("chargeId", chargeId.toString())
                .put("amount", 120.00).put("currency", "BRL");
        send(charge);
        state.resultEventId = UUID.randomUUID();
        var declined = event("payment.declined", state.resultEventId, UUID.fromString(charge.path("eventId").asText()));
        declined.putObject("data").put("estimateId", state.estimateId.toString()).put("chargeId", chargeId.toString())
                .put("amount", 120.00).put("currency", "BRL");
        send(declined);
        send(declined);
        state.inboxEventCount = countInbox(state.resultEventId);
    }

    @When("o Billing informa que falta uma peça")
    public void billingReportsMissingPart() throws Exception {
        var failure = event("estimate.creation-failed", UUID.randomUUID(), state.openingEventId);
        state.resultEventId = UUID.fromString(failure.path("eventId").asText());
        failure.putObject("data").put("code", "PART_NOT_FOUND").put("message", "Peça não encontrada");
        send(failure);
        state.inboxEventCount = countInbox(state.resultEventId);
    }

    @When("a oficina envia o orçamento e o Billing o cancela por falta de peça")
    public void billingCancelsEstimateAfterFailedReservation() throws Exception {
        createEstimate();
        submitEstimateForReservation();
        // A causa é o parts.reservation-failed do Execution, que a OS não recebe.
        var cancelled = event("estimate.cancelled", UUID.randomUUID(), UUID.randomUUID());
        state.resultEventId = UUID.fromString(cancelled.path("eventId").asText());
        cancelled.putObject("data").put("estimateId", state.estimateId.toString())
                .put("code", "INSUFFICIENT_PART_STOCK").put("reason", "Estoque insuficiente");
        send(cancelled);
        state.inboxEventCount = countInbox(state.resultEventId);
    }

    @Given("uma OS com orçamento aguardando aprovação")
    public void workOrderWaitingApproval() throws Exception {
        openWorkOrder();
        billingCreatesEstimateAndReservesParts();
        assertEquals("WAITING_APPROVAL", status().path("status").asText());
    }

    @When("o cliente recusa o orçamento")
    public void customerRejectsEstimate() throws Exception {
        releaseParts("CUSTOMER_REJECTION");
    }

    @When("o orçamento expira")
    public void estimateExpires() throws Exception {
        releaseParts("ESTIMATE_EXPIRED");
    }

    @When("a execução falha depois de iniciada")
    public void executionFailsAfterStarting() throws Exception {
        var enqueued = event("execution.enqueued", UUID.randomUUID(), state.approvalEventId);
        enqueued.putObject("data").put("estimateId", state.estimateId.toString())
                .put("reservationId", state.estimateId.toString());
        send(enqueued);
        state.resultEventId = UUID.randomUUID();
        var failed = event("execution.failed", state.resultEventId, UUID.fromString(enqueued.path("eventId").asText()));
        failed.putObject("data").put("estimateId", state.estimateId.toString())
                .put("code", "EXECUTION_FAILED").put("reason", "Falha no reparo");
        send(failed);
        state.inboxEventCount = countInbox(state.resultEventId);
    }

    @When("o mesmo evento de orçamento é entregue duas vezes")
    public void duplicateEstimateMessage() throws Exception {
        changeStatus("DIAGNOSIS");
        state.estimateCreated = buildEstimateCreated();
        send(state.estimateCreated);
        send(state.estimateCreated);
        state.inboxEventCount = countInbox(UUID.fromString(state.estimateCreated.path("eventId").asText()));
        state.resultingStatus = status().path("estimateProgress").asText();
    }

    @Then("a OS fica entregue com pagamento confirmado")
    public void workOrderIsDeliveredAndPaid() {
        var current = status();
        assertEquals("DELIVERED", current.path("status").asText());
        assertEquals("CONFIRMED", current.path("paymentStatus").asText());
    }

    @Then("a OS continua concluída com pagamento recusado e a entrega bloqueada")
    public void workOrderKeepsDeclinedPaymentAndBlocksDelivery() {
        var current = status();
        assertEquals("COMPLETED", current.path("status").asText());
        assertEquals("DECLINED", current.path("paymentStatus").asText());
        assertFalse(current.hasNonNull("cancellationReason"));
        assertEquals(1, state.inboxEventCount, "A recusa do pagamento deve ser registrada uma única vez");
        given().auth().oauth2(state.token).contentType("application/json").body("{\"status\":\"DELIVERED\"}")
                .patch(WORK_ORDERS_PATH + "/" + state.workOrderId + "/status").then().statusCode(422);
    }

    @Then("o orçamento fica marcado como falho")
    public void estimateIsFailed() {
        var current = status();
        assertEquals("FALHOU", current.path("estimateProgress").asText());
        assertEquals("Peça não encontrada", current.path("estimateFailureReason").asText());
        assertEquals(1, state.inboxEventCount, "A falha de estoque deve ser registrada na inbox uma única vez");
    }

    @Then("a OS continua em diagnóstico e exibe o motivo da falta de peça")
    public void orderStaysInDiagnosisWithReservationFailure() {
        var current = status();
        assertEquals("DIAGNOSIS", current.path("status").asText());
        assertEquals("Estoque insuficiente", current.path("estimateFailureReason").asText());
        assertEquals(1, state.inboxEventCount, "O cancelamento deve ser registrado uma única vez");
    }

    @Then("a OS é concluída com cancelamento por recusa")
    public void orderIsCancelledByRejection() {
        var current = status();
        assertEquals("COMPLETED", current.path("status").asText());
        assertEquals("recusa", current.path("cancellationReason").asText());
        assertEquals(1, state.inboxEventCount, "A confirmação da compensação deve ser registrada uma única vez");
    }

    @Then("a OS é concluída com cancelamento por expiração")
    public void orderIsCancelledByExpiration() {
        var current = status();
        assertEquals("COMPLETED", current.path("status").asText());
        assertEquals("expiração", current.path("cancellationReason").asText());
        assertEquals(1, state.inboxEventCount, "A confirmação da compensação deve ser registrada uma única vez");
    }

    @Then("a OS permanece em execução e exibe o motivo para revisão manual")
    public void orderRemainsInProgressForManualReview() {
        var current = status();
        assertEquals("IN_PROGRESS", current.path("status").asText());
        assertEquals("Falha no reparo", current.path("manualReviewReason").asText());
        assertEquals(1, state.inboxEventCount, "A falha de execução deve ser registrada na inbox uma única vez");
    }

    @Then("o evento é registrado uma única vez")
    public void eventIsRecordedOnce() {
        assertEquals(1, state.inboxEventCount);
        assertEquals("CRIADO", state.resultingStatus);
    }

    private void createEstimate() throws Exception {
        changeStatus("DIAGNOSIS");
        state.estimateCreated = buildEstimateCreated();
        send(state.estimateCreated);
    }

    private ObjectNode buildEstimateCreated() {
        var created = event("estimate.created", UUID.randomUUID(), state.openingEventId);
        var data = created.putObject("data");
        data.put("estimateId", state.estimateId.toString());
        data.put("totalAmount", 120.00);
        data.putArray("services").add(mapper.createObjectNode().put("catalogItemId", UUID.randomUUID().toString())
                .put("name", "Revisão do freio").put("quantity", 1).put("unitPrice", 100.00));
        data.putArray("parts").add(mapper.createObjectNode().put("catalogItemId", state.partId.toString())
                .put("name", "Pastilha").put("quantity", 1).put("unitPrice", 20.00));
        return created;
    }

    private void submitEstimateForReservation() {
        given().auth().oauth2(state.token).contentType("application/json").body("{}")
                .post(WORK_ORDERS_PATH + "/" + state.workOrderId + "/estimate")
                .then().statusCode(202);
    }

    private void releaseParts(String reason) throws Exception {
        var released = event("parts.released", UUID.randomUUID(), state.approvalEventId);
        state.resultEventId = UUID.fromString(released.path("eventId").asText());
        released.putObject("data").put("estimateId", state.estimateId.toString())
                .put("reservationId", state.estimateId.toString())
                .put("reason", reason);
        send(released);
        state.inboxEventCount = countInbox(state.resultEventId);
    }

    private void changeStatus(String nextStatus) {
        given().auth().oauth2(state.token).contentType("application/json")
                .body(mapper.createObjectNode().put("status", nextStatus).toString())
                .patch(WORK_ORDERS_PATH + "/" + state.workOrderId + "/status").then().statusCode(200);
    }

    private ObjectNode readOutbox(String eventType) throws Exception {
        String payload = await(() -> Panache.withSession(() -> Panache.getSession().flatMap(session -> session
                .createNativeQuery("""
                        SELECT CAST(payload AS text) FROM oficina_mecanica.work_order_outbox
                        WHERE work_order_id = :id AND event_type = :eventType
                        """, String.class).setParameter("id", state.workOrderId).setParameter("eventType", eventType)
                .getSingleResult())));
        return (ObjectNode) mapper.readTree(payload);
    }

    private ObjectNode event(String type, UUID eventId, UUID causationId) {
        return mapper.createObjectNode().put("eventId", eventId.toString()).put("type", type).put("version", 1)
                .put("sagaId", state.sagaId.toString()).put("correlationId", state.correlationId.toString())
                .put("causationId", causationId.toString()).put("workOrderId", state.workOrderId.toString())
                .put("occurredAt", Instant.now().toString());
    }

    private void send(ObjectNode event) throws Exception {
        state.sqs.sendMessage(builder -> builder.queueUrl(state.queueUrl).messageBody(event.toString())
                .messageGroupId(state.workOrderId.toString()).messageDeduplicationId(UUID.randomUUID().toString()));
        await(consumer::receive);
    }

    private JsonNode status() {
        return given().auth().oauth2(state.token).get(WORK_ORDERS_PATH + "/" + state.workOrderId).then().statusCode(200)
                .extract().response().as(JsonNode.class);
    }

    private long countInbox(UUID eventId) {
        return await(() -> Panache.withSession(() -> Panache.getSession().flatMap(session -> session
                .createNativeQuery("SELECT count(*) FROM oficina_mecanica.work_order_inbox WHERE event_id = :eventId",
                        Long.class).setParameter("eventId", eventId).getSingleResult())));
    }

    private void seedParticipants() {
        var customer = new Customer();
        customer.setFirstName("Maria");
        customer.setLastName("Silva");
        customer.setEmail("bdd." + UUID.randomUUID() + "@example.com");
        customer.setPhoneNumber("+5511999999999");
        customer.setDocument("DOC-" + UUID.randomUUID());
        customer.setDocumentType(DocumentType.CPF);
        state.customerId = await(() -> Panache.withTransaction(() -> customers.save(customer))).getId();
        var vehicle = new Vehicle();
        vehicle.setLicensePlate("BDD" + String.format("%04d", java.util.concurrent.ThreadLocalRandom.current()
                .nextInt(10_000)));
        vehicle.setManufacturer("Fiat");
        vehicle.setModel("Uno");
        vehicle.setColor("Branco");
        vehicle.setYear(2020);
        vehicle.setKmDriven(1000L);
        vehicle.setType(VehicleType.CAR);
        state.vehicleId = await(() -> Panache.withTransaction(() -> vehicles.save(vehicle))).getId();
    }

    private <T> T await(Supplier<Uni<T>> action) {
        try {
            return VertxContextSupport.subscribeAndAwait(action);
        } catch (Throwable failure) {
            throw new IllegalStateException(failure);
        }
    }
}
