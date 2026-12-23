package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import jakarta.inject.Inject;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.customer.adapter.out.persistence.CustomerRepository;
import br.com.fiap.postech.soat16.fase1.customer.domain.model.Customer;
import br.com.fiap.postech.soat16.fase1.customer.domain.model.enums.DocumentType;
import br.com.fiap.postech.soat16.fase1.vehicle.adapter.out.persistence.VehicleRepository;
import br.com.fiap.postech.soat16.fase1.vehicle.domain.model.Vehicle;
import br.com.fiap.postech.soat16.fase1.vehicle.domain.model.enums.VehicleType;
import br.com.fiap.postech.soat16.fase1.workorder.adapter.out.persistence.WorkOrderRepository;
import br.com.fiap.postech.soat16.fase1.workorder.application.command.OpenWorkOrderCommand;
import br.com.fiap.postech.soat16.fase1.workorder.application.port.out.PaymentEventPort;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.WorkOrder;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderPriority;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderStatus;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.smallrye.mutiny.Uni;

@QuarkusTest
@QuarkusTestResource(br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.PostgresTestResource.class)
class PaymentEventJournalIT {
    @Inject PaymentEventJournal journal;
    @Inject WorkOrderEventJournal openingJournal;
    @Inject WorkOrderRepository workOrderRepository;
    @Inject CustomerRepository customerRepository;
    @Inject VehicleRepository vehicleRepository;

    @Test
    void chargeAndConfirmationAreIdempotentAndCausallyOrdered() {
        Fixture fixture = fixture();
        UUID chargeEventId = UUID.randomUUID();
        var chargeIssued = new PaymentEventPort.Event(chargeEventId, "billing.charge-issued", fixture.workOrderId(),
                fixture.executionEventId(), fixture.sagaId(), fixture.correlationId(), fixture.estimateId(),
                fixture.chargeId(), fixture.amount(), "BRL");

        Object[] state = await(() -> Panache.withSession(() -> Panache.getSession().flatMap(session -> session
                .createNativeQuery("""
                        SELECT w.status, w.cancelled_at, w.final_value, pp.payment_status, p.status,
                            p.estimate_id, p.saga_id, p.correlation_id,
                            (SELECT count(*) FROM oficina_mecanica.work_order_inbox i
                             WHERE i.event_id=:executionId AND i.event_type='execution.completed')
                        FROM oficina_mecanica.work_order w
                        JOIN oficina_mecanica.work_order_payment_projection pp USING (work_order_id)
                        JOIN oficina_mecanica.work_order_estimate_projection p USING (work_order_id)
                        WHERE w.work_order_id=:id
                        """, Object[].class).setParameter("executionId", fixture.executionEventId())
                .setParameter("id", fixture.workOrderId()).getSingleResult())));
        assertEquals("COMPLETED", state[0]);
        assertEquals(null, state[1]);
        assertEquals(fixture.amount(), state[2]);
        assertEquals("PENDING", state[3]);
        assertEquals("CRIADO", state[4]);
        assertEquals(fixture.estimateId(), state[5]);
        assertEquals(fixture.sagaId(), state[6]);
        assertEquals(fixture.correlationId(), state[7]);
        assertEquals(1L, ((Number) state[8]).longValue());

        assertEquals(PaymentEventPort.Outcome.APPLIED, await(() -> journal.record(chargeIssued)));
        assertEquals(PaymentEventPort.Outcome.DUPLICATE, await(() -> journal.record(chargeIssued)));

        UUID redeliveredChargeEventId = UUID.randomUUID();
        var redeliveredCharge = new PaymentEventPort.Event(redeliveredChargeEventId, "billing.charge-issued",
                fixture.workOrderId(), fixture.executionEventId(), fixture.sagaId(), fixture.correlationId(),
                fixture.estimateId(), fixture.chargeId(), fixture.amount(), "BRL");
        assertEquals(PaymentEventPort.Outcome.APPLIED, await(() -> journal.record(redeliveredCharge)));

        UUID conflictingChargeEventId = UUID.randomUUID();
        var conflictingCharge = new PaymentEventPort.Event(conflictingChargeEventId, "billing.charge-issued",
                fixture.workOrderId(), fixture.executionEventId(), fixture.sagaId(), fixture.correlationId(),
                fixture.estimateId(), fixture.chargeId(), new BigDecimal("999.00"), "BRL");
        assertThrows(IllegalStateException.class, () -> await(() -> journal.record(conflictingCharge)));
        assertEquals(0L, inboxCount(conflictingChargeEventId));

        UUID confirmationEventId = UUID.randomUUID();
        var outOfOrder = new PaymentEventPort.Event(confirmationEventId, "payment.confirmed", fixture.workOrderId(),
                UUID.randomUUID(), fixture.sagaId(), fixture.correlationId(), fixture.estimateId(), fixture.chargeId(),
                fixture.amount(), "BRL");
        assertThrows(IllegalStateException.class, () -> await(() -> journal.record(outOfOrder)));
        assertEquals(0L, inboxCount(confirmationEventId));

        var confirmed = new PaymentEventPort.Event(confirmationEventId, "payment.confirmed", fixture.workOrderId(),
                chargeEventId, fixture.sagaId(), fixture.correlationId(), fixture.estimateId(), fixture.chargeId(),
                fixture.amount(), "BRL");
        assertEquals(PaymentEventPort.Outcome.APPLIED, await(() -> journal.record(confirmed)));
        assertEquals(PaymentEventPort.Outcome.DUPLICATE, await(() -> journal.record(confirmed)));

        var redeliveredConfirmation = new PaymentEventPort.Event(UUID.randomUUID(), "payment.confirmed",
                fixture.workOrderId(), chargeEventId, fixture.sagaId(), fixture.correlationId(), fixture.estimateId(),
                fixture.chargeId(), fixture.amount(), "BRL");
        assertEquals(PaymentEventPort.Outcome.APPLIED, await(() -> journal.record(redeliveredConfirmation)));

        UUID conflictingConfirmationEventId = UUID.randomUUID();
        var conflictingConfirmation = new PaymentEventPort.Event(conflictingConfirmationEventId, "payment.confirmed",
                fixture.workOrderId(), chargeEventId, fixture.sagaId(), fixture.correlationId(), fixture.estimateId(),
                fixture.chargeId(), fixture.amount(), "USD");
        assertThrows(IllegalStateException.class, () -> await(() -> journal.record(conflictingConfirmation)));
        assertEquals(0L, inboxCount(conflictingConfirmationEventId));
        assertEquals("CONFIRMED", paymentStatus(fixture.workOrderId()));
    }

    @Test
    @DisplayName("Recusa só é aplicada à cobrança emitida e não pode virar confirmação")
    void declinedPaymentIsIdempotentAndMatchesTheIssuedCharge() {
        Fixture fixture = fixture();
        UUID chargeEventId = UUID.randomUUID();
        var chargeIssued = event(fixture, chargeEventId, "billing.charge-issued", fixture.executionEventId(),
                fixture.amount());
        assertEquals(PaymentEventPort.Outcome.APPLIED, await(() -> journal.record(chargeIssued)));

        var wrongAmount = event(fixture, UUID.randomUUID(), "payment.declined", chargeEventId, new BigDecimal("999.00"));
        assertThrows(IllegalStateException.class, () -> await(() -> journal.record(wrongAmount)));
        var wrongCause = event(fixture, UUID.randomUUID(), "payment.declined", UUID.randomUUID(), fixture.amount());
        assertThrows(IllegalStateException.class, () -> await(() -> journal.record(wrongCause)));
        assertEquals(0L, inboxCount(wrongAmount.eventId()));
        assertEquals("PENDING", paymentStatus(fixture.workOrderId()));

        var declined = event(fixture, UUID.randomUUID(), "payment.declined", chargeEventId, fixture.amount());
        assertEquals(PaymentEventPort.Outcome.APPLIED, await(() -> journal.record(declined)));
        assertEquals(PaymentEventPort.Outcome.DUPLICATE, await(() -> journal.record(declined)));

        var confirmed = event(fixture, UUID.randomUUID(), "payment.confirmed", chargeEventId, fixture.amount());
        assertThrows(IllegalStateException.class, () -> await(() -> journal.record(confirmed)));
        assertEquals("DECLINED", paymentStatus(fixture.workOrderId()));
    }

    @Test
    @DisplayName("Tipo de pagamento desconhecido é rejeitado sem alterar a projeção")
    void rejectsUnsupportedPaymentEventWithoutSideEffects() {
        Fixture fixture = fixture();
        UUID chargeEventId = UUID.randomUUID();
        var chargeIssued = event(fixture, chargeEventId, "billing.charge-issued", fixture.executionEventId(),
                fixture.amount());
        assertEquals(PaymentEventPort.Outcome.APPLIED, await(() -> journal.record(chargeIssued)));

        var unsupported = event(fixture, UUID.randomUUID(), "payment.refunded", chargeEventId, fixture.amount());

        assertThrows(IllegalStateException.class, () -> await(() -> journal.record(unsupported)));
        assertEquals(0L, inboxCount(unsupported.eventId()));
        assertEquals("PENDING", paymentStatus(fixture.workOrderId()));
    }

    private PaymentEventPort.Event event(Fixture fixture, UUID eventId, String type, UUID causationId, BigDecimal amount) {
        return new PaymentEventPort.Event(eventId, type, fixture.workOrderId(), causationId, fixture.sagaId(),
                fixture.correlationId(), fixture.estimateId(), fixture.chargeId(), amount, "BRL");
    }

    private Fixture fixture() {
        Customer customer = new Customer();
        customer.setFirstName("Teste");
        customer.setLastName("Pagamento");
        customer.setEmail("payment-" + UUID.randomUUID() + "@example.com");
        customer.setPhoneNumber("+5511999999999");
        customer.setDocument("DOC-" + UUID.randomUUID());
        customer.setDocumentType(DocumentType.CPF);
        Vehicle vehicle = new Vehicle();
        vehicle.setLicensePlate("PAY" + UUID.randomUUID().toString().replaceAll("[^0-9]", "").substring(0, 1) + "A"
                + UUID.randomUUID().toString().replaceAll("[^0-9]", "").substring(0, 2));
        vehicle.setManufacturer("VW");
        vehicle.setModel("Gol");
        vehicle.setColor("Prata");
        vehicle.setYear(2020);
        vehicle.setKmDriven(10_000L);
        vehicle.setType(VehicleType.CAR);
        var amount = new BigDecimal("125.50");
        UUID estimateId = UUID.randomUUID();
        UUID chargeId = UUID.randomUUID();
        UUID executionEventId = UUID.randomUUID();
        try {
            return await(() -> Panache.withTransaction(() -> customerRepository.save(customer)
                    .flatMap(savedCustomer -> vehicleRepository.save(vehicle).flatMap(savedVehicle -> {
                        var request = new OpenWorkOrderCommand(savedCustomer.getId(), savedVehicle.getId(), "Teste",
                                WorkOrderPriority.LOW, null,
                                List.of(new OpenWorkOrderCommand.RequestedService(UUID.randomUUID())), List.of());
                        WorkOrder order = WorkOrder.open(savedCustomer, savedVehicle, null, "Teste",
                                WorkOrderPriority.LOW, LocalDateTime.now());
                        return workOrderRepository.save(order).flatMap(savedOrder -> openingJournal.recordOpening(
                                savedOrder.getId(), request, savedCustomer.getEmail()).chain(() -> Panache.getSession()
                                        .flatMap(session -> session.createNativeQuery("""
                                                UPDATE oficina_mecanica.work_order_estimate_projection
                                                SET status='CRIADO', estimate_id=:estimateId,
                                                    estimate_data=CAST('{"estimateId":"fixture"}' AS jsonb)
                                                WHERE work_order_id=:id
                                                """).setParameter("estimateId", estimateId)
                                                .setParameter("id", savedOrder.getId()).executeUpdate()))
                                        .chain(() -> {
                                            savedOrder.setStatus(WorkOrderStatus.COMPLETED);
                                            savedOrder.setClosedAt(LocalDateTime.now());
                                            savedOrder.setFinalValue(amount);
                                            savedOrder.setPaymentStatus(
                                                    br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.PaymentStatus.PENDING);
                                            return workOrderRepository.save(savedOrder);
                                        })
                                        .chain(() -> Panache.getSession().flatMap(session -> session.createNativeQuery("""
                                                INSERT INTO oficina_mecanica.work_order_inbox
                                                    (event_id, work_order_id, event_type)
                                                VALUES (:eventId, :id, 'execution.completed')
                                                """).setParameter("eventId", executionEventId)
                                                .setParameter("id", savedOrder.getId()).executeUpdate()))
                                        .chain(() -> Panache.getSession().flatMap(session -> session.createNativeQuery("""
                                                SELECT saga_id, correlation_id FROM
                                                oficina_mecanica.work_order_estimate_projection
                                                WHERE work_order_id=:id
                                                """, Object[].class).setParameter("id", savedOrder.getId())
                                                .getSingleResult()))
                                        .map(ids -> new Fixture(savedOrder.getId(), estimateId, chargeId, amount,
                                                executionEventId, (UUID) ids[0], (UUID) ids[1])));
                    }))));
        } catch (Throwable failure) {
            throw new IllegalStateException("Could not seed payment journal fixture", failure);
        }
    }

    private long inboxCount(UUID eventId) {
        return await(() -> Panache.withSession(() -> Panache.getSession().flatMap(session -> session.createNativeQuery(
                "SELECT count(*) FROM oficina_mecanica.work_order_inbox WHERE event_id=:id", Long.class)
                .setParameter("id", eventId).getSingleResult())));
    }

    private String paymentStatus(UUID workOrderId) {
        return await(() -> Panache.withSession(() -> Panache.getSession().flatMap(session -> session.createNativeQuery(
                "SELECT payment_status FROM oficina_mecanica.work_order_payment_projection WHERE work_order_id=:id", String.class)
                .setParameter("id", workOrderId).getSingleResult())));
    }

    private <T> T await(Supplier<Uni<T>> action) {
        try {
            return VertxContextSupport.subscribeAndAwait(action);
        } catch (Throwable failure) {
            throw new IllegalStateException("Reactive integration test operation failed", failure);
        }
    }

    private record Fixture(UUID workOrderId, UUID estimateId, UUID chargeId, BigDecimal amount,
            UUID executionEventId, UUID sagaId, UUID correlationId) { }
}
