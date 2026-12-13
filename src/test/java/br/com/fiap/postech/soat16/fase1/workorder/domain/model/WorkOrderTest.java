package br.com.fiap.postech.soat16.fase1.workorder.domain.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.customer.domain.model.Customer;
import br.com.fiap.postech.soat16.fase1.vehicle.domain.model.Vehicle;
import br.com.fiap.postech.soat16.fase1.workorder.domain.exception.EstimateNotApprovedException;
import br.com.fiap.postech.soat16.fase1.workorder.domain.exception.InvalidWorkOrderStatusTransitionException;
import br.com.fiap.postech.soat16.fase1.workorder.domain.exception.WorkOrderLockedException;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderPriority;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderStatus;

@DisplayName("WorkOrder model — Unit Tests")
class WorkOrderTest {

    private WorkOrder workOrder(UUID id, WorkOrderStatus status) {
        WorkOrder workOrder = new WorkOrder();
        workOrder.setId(id);
        workOrder.setCustomer(new Customer());
        workOrder.setVehicle(new Vehicle());
        workOrder.setDescription("Troca de pastilhas de freio");
        workOrder.setPriority(WorkOrderPriority.HIGH);
        workOrder.setStatus(status);
        workOrder.setOpenedAt(LocalDateTime.now());
        workOrder.setEstimatedValue(new BigDecimal("150.00"));
        return workOrder;
    }

    @Nested
    @DisplayName("equality")
    class Equality {

        @Test
        @DisplayName("work orders with the same id are equal regardless of other fields")
        void equalByIdRegardlessOfOtherFields() {
            UUID id = UUID.randomUUID();
            WorkOrder open = workOrder(id, WorkOrderStatus.RECEIVED);
            WorkOrder completed = workOrder(id, WorkOrderStatus.COMPLETED);

            assertEquals(open, completed);
            assertEquals(open.hashCode(), completed.hashCode());
        }

        @Test
        @DisplayName("work orders with different ids are not equal")
        void notEqualWhenIdsDiffer() {
            WorkOrder a = workOrder(UUID.randomUUID(), WorkOrderStatus.RECEIVED);
            WorkOrder b = workOrder(UUID.randomUUID(), WorkOrderStatus.RECEIVED);

            assertNotEquals(a, b);
        }

        @Test
        @DisplayName("a work order is not equal to null or to an unrelated type")
        void notEqualToNullOrUnrelatedType() {
            WorkOrder a = workOrder(UUID.randomUUID(), WorkOrderStatus.RECEIVED);

            assertNotEquals(null, a);
            assertNotEquals("not-a-work-order", a);
        }
    }

    @Nested
    @DisplayName("propriedade")
    class Ownership {

        @Test
        @DisplayName("pertence ao cliente que a abriu")
        void ownedByItsCustomer() {
            UUID customerId = UUID.randomUUID();
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.RECEIVED);
            order.getCustomer().setId(customerId);

            assertTrue(order.isOwnedBy(customerId));
        }

        @Test
        @DisplayName("não pertence a outro cliente")
        void notOwnedByAnotherCustomer() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.RECEIVED);
            order.getCustomer().setId(UUID.randomUUID());

            assertFalse(order.isOwnedBy(UUID.randomUUID()));
        }

        @Test
        @DisplayName("não pertence a ninguém sem identificador de cliente dos dois lados")
        void notOwnedWithoutIdentifiers() {
            WorkOrder withoutCustomer = workOrder(UUID.randomUUID(), WorkOrderStatus.RECEIVED);
            withoutCustomer.setCustomer(null);
            WorkOrder unsavedCustomer = workOrder(UUID.randomUUID(), WorkOrderStatus.RECEIVED);

            assertFalse(withoutCustomer.isOwnedBy(UUID.randomUUID()));
            assertFalse(unsavedCustomer.isOwnedBy(null));
            assertFalse(unsavedCustomer.isOwnedBy(UUID.randomUUID()));
        }
    }

    @Nested
    @DisplayName("opening")
    class Opening {

        @Test
        @DisplayName("opens with domain defaults")
        void opensWithDomainDefaults() {
            Customer customer = new Customer();
            Vehicle vehicle = new Vehicle();
            LocalDateTime openedAt = LocalDateTime.of(2026, 1, 10, 9, 30);

            WorkOrder result = WorkOrder.open(customer, vehicle, null, "Revisao geral", null, openedAt);

            assertEquals(customer, result.getCustomer());
            assertEquals(vehicle, result.getVehicle());
            assertEquals("Revisao geral", result.getDescription());
            assertEquals(WorkOrderPriority.MEDIUM, result.getPriority());
            assertEquals(WorkOrderStatus.RECEIVED, result.getStatus());
            assertEquals(openedAt, result.getOpenedAt());
        }
    }

    @Nested
    @DisplayName("status transitions")
    class StatusTransitions {

        private static final LocalDateTime CHANGED_AT = LocalDateTime.of(2026, 1, 10, 10, 0);

        @Test
        @DisplayName("advances one lifecycle step and returns its history")
        void advancesAndReturnsHistory() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.RECEIVED);

            WorkOrderHistory history = order.transitionTo(WorkOrderStatus.DIAGNOSIS, false, CHANGED_AT);

            assertEquals(WorkOrderStatus.DIAGNOSIS, order.getStatus());
            assertEquals(WorkOrderStatus.RECEIVED, history.getPreviousStatus());
            assertEquals(WorkOrderStatus.DIAGNOSIS, history.getNewStatus());
            assertEquals(CHANGED_AT, history.getChangedAt());
            assertEquals(order, history.getWorkOrder());
        }

        @Test
        @DisplayName("rejects skipped lifecycle steps")
        void rejectsSkippedSteps() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.RECEIVED);

            assertThrows(InvalidWorkOrderStatusTransitionException.class,
                    () -> order.transitionTo(WorkOrderStatus.IN_PROGRESS, true, CHANGED_AT));
        }

        @Test
        @DisplayName("requires an approved estimate before execution")
        void requiresApprovedEstimate() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.WAITING_APPROVAL);

            assertThrows(EstimateNotApprovedException.class,
                    () -> order.transitionTo(WorkOrderStatus.IN_PROGRESS, false, CHANGED_AT));
        }

        @Test
        @DisplayName("requires the dedicated close behavior to complete")
        void rejectsGenericCompletion() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.IN_PROGRESS);

            assertThrows(InvalidWorkOrderStatusTransitionException.class,
                    () -> order.transitionTo(WorkOrderStatus.COMPLETED, true, CHANGED_AT));
        }

        @Test
        @DisplayName("locks terminal work orders")
        void locksTerminalOrders() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.DELIVERED);

            assertThrows(WorkOrderLockedException.class,
                    () -> order.transitionTo(WorkOrderStatus.DIAGNOSIS, false, CHANGED_AT));
        }

        @Test
        @DisplayName("keeps failed execution in progress and locks it for manual review")
        void marksExecutionForManualReviewWithoutCancelling() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.IN_PROGRESS);

            order.markUnderManualReview("Falha no reparo", CHANGED_AT);

            assertEquals(WorkOrderStatus.IN_PROGRESS, order.getStatus());
            assertEquals("Falha no reparo", order.getManualReviewReason());
            assertEquals(CHANGED_AT, order.getManualReviewAt());
            assertNull(order.getCancelledAt());
            assertThrows(WorkOrderLockedException.class,
                    () -> order.transitionTo(WorkOrderStatus.COMPLETED, true, CHANGED_AT.plusMinutes(1)));
        }

        @Test
        @DisplayName("requires an active execution and a nonblank reason for manual review")
        void rejectsInvalidManualReview() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.DIAGNOSIS);

            assertThrows(IllegalArgumentException.class,
                    () -> order.markUnderManualReview("Falha", CHANGED_AT));
            order.setStatus(WorkOrderStatus.IN_PROGRESS);
            assertThrows(IllegalArgumentException.class,
                    () -> order.markUnderManualReview("  ", CHANGED_AT));
        }

        @Test
        @DisplayName("entrega uma OS concluída e registra o histórico")
        void deliversCompletedOrder() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.COMPLETED);
            order.setPaymentStatus(br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.PaymentStatus.CONFIRMED);

            WorkOrderHistory history = order.transitionTo(
                    WorkOrderStatus.DELIVERED,
                    true,
                    CHANGED_AT);

            assertEquals(WorkOrderStatus.DELIVERED, order.getStatus());
            assertEquals(WorkOrderStatus.COMPLETED, history.getPreviousStatus());
            assertEquals(WorkOrderStatus.DELIVERED, history.getNewStatus());
        }

        @Test
        @DisplayName("bloqueia a entrega enquanto o pagamento não foi confirmado")
        void rejectsDeliveryWithoutConfirmedPayment() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.COMPLETED);

            assertThrows(br.com.fiap.postech.soat16.fase1.workorder.domain.exception.PaymentNotConfirmedException.class,
                    () -> order.transitionTo(WorkOrderStatus.DELIVERED, true, CHANGED_AT));
        }
    }

    @Nested
    @DisplayName("closing")
    class Closing {

        @Test
        @DisplayName("conclui por recusa somente depois da confirmação de liberação")
        void cancelsAfterConfirmedCustomerRejection() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.WAITING_APPROVAL);
            LocalDateTime rejectedAt = LocalDateTime.of(2026, 1, 10, 17, 0);

            WorkOrderHistory history = order.cancelByCustomerRejection(rejectedAt);

            assertEquals(WorkOrderStatus.COMPLETED, order.getStatus());
            assertEquals(rejectedAt, order.getCancelledAt());
            assertEquals(rejectedAt, order.getClosedAt());
            assertEquals("recusa", order.getCancellationReason());
            assertEquals(WorkOrderStatus.COMPLETED, history.getNewStatus());
            assertNotNull(history.getWorkOrder());
        }

        @Test
        @DisplayName("não permite cancelamento por recusa fora de WAITING_APPROVAL")
        void rejectsCustomerRejectionOutsideApproval() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.DIAGNOSIS);

            assertThrows(InvalidWorkOrderStatusTransitionException.class,
                    () -> order.cancelByCustomerRejection(LocalDateTime.now()));
        }

        @Test
        @DisplayName("conclui por expiração após a confirmação da liberação")
        void cancelsAfterConfirmedEstimateExpiration() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.WAITING_APPROVAL);
            LocalDateTime expiredAt = LocalDateTime.of(2026, 1, 10, 17, 0);

            WorkOrderHistory history = order.cancelByEstimateExpiration(expiredAt);

            assertEquals(WorkOrderStatus.COMPLETED, order.getStatus());
            assertEquals(expiredAt, order.getCancelledAt());
            assertEquals(expiredAt, order.getClosedAt());
            assertEquals("expiração", order.getCancellationReason());
            assertEquals(WorkOrderStatus.COMPLETED, history.getNewStatus());
        }

        @Test
        @DisplayName("não permite cancelar por expiração fora de WAITING_APPROVAL")
        void rejectsEstimateExpirationOutsideApproval() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.DIAGNOSIS);

            assertThrows(InvalidWorkOrderStatusTransitionException.class,
                    () -> order.cancelByEstimateExpiration(LocalDateTime.now()));
        }

        @Test
        @DisplayName("uses estimated value when final value is omitted")
        void closesUsingEstimatedValue() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.IN_PROGRESS);
            LocalDateTime closedAt = LocalDateTime.of(2026, 1, 10, 17, 0);

            WorkOrderHistory history = order.close(null, true, closedAt);

            assertEquals(WorkOrderStatus.COMPLETED, order.getStatus());
            assertEquals(new BigDecimal("150.00"), order.getFinalValue());
            assertEquals(closedAt, order.getClosedAt());
            assertEquals(WorkOrderStatus.COMPLETED, history.getNewStatus());
        }

        @Test
        @DisplayName("requires an approved estimate")
        void rejectsCloseWithoutApprovedEstimate() {
            WorkOrder order = workOrder(UUID.randomUUID(), WorkOrderStatus.IN_PROGRESS);

            assertThrows(EstimateNotApprovedException.class,
                    () -> order.close(null, false, LocalDateTime.of(2026, 1, 10, 17, 0)));
        }
    }


}
