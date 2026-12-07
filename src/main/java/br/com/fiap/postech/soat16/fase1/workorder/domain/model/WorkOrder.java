package br.com.fiap.postech.soat16.fase1.workorder.domain.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import br.com.fiap.postech.soat16.fase1.customer.domain.model.Customer;
import br.com.fiap.postech.soat16.fase1.shared.domain.model.audit.AuditableEntity;
import br.com.fiap.postech.soat16.fase1.vehicle.domain.model.Vehicle;
import br.com.fiap.postech.soat16.fase1.worker.domain.model.Worker;
import br.com.fiap.postech.soat16.fase1.workorder.domain.exception.EstimateNotApprovedException;
import br.com.fiap.postech.soat16.fase1.workorder.domain.exception.InvalidWorkOrderStatusTransitionException;
import br.com.fiap.postech.soat16.fase1.workorder.domain.exception.PaymentNotConfirmedException;
import br.com.fiap.postech.soat16.fase1.workorder.domain.exception.WorkOrderLockedException;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.PaymentStatus;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderPriority;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderStatus;

import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true, callSuper = false)
public class WorkOrder extends AuditableEntity {

    private static final Map<WorkOrderStatus, WorkOrderStatus> FORWARD_TRANSITIONS = Map.of(
            WorkOrderStatus.RECEIVED, WorkOrderStatus.DIAGNOSIS,
            WorkOrderStatus.DIAGNOSIS, WorkOrderStatus.WAITING_APPROVAL,
            WorkOrderStatus.WAITING_APPROVAL, WorkOrderStatus.IN_PROGRESS
    );

    @EqualsAndHashCode.Include
    private UUID id;

    private Customer customer;

    private Vehicle vehicle;

    private Worker assignedWorker;

    private String description;

    private WorkOrderPriority priority;

    private WorkOrderStatus status;

    private LocalDateTime openedAt;

    private LocalDateTime closedAt;

    private LocalDateTime cancelledAt;

    private String cancellationReason;

    private BigDecimal estimatedValue;

    private BigDecimal finalValue;

    private PaymentStatus paymentStatus;

    private UUID chargeId;

    private BigDecimal chargeAmount;

    private String chargeCurrency;

    private String manualReviewReason;

    private LocalDateTime manualReviewAt;

    public static WorkOrder open(Customer customer, Vehicle vehicle, Worker assignedWorker,
            String description, WorkOrderPriority priority, LocalDateTime openedAt) {
        var workOrder = new WorkOrder();
        workOrder.customer = customer;
        workOrder.vehicle = vehicle;
        workOrder.assignedWorker = assignedWorker;
        workOrder.description = description;
        workOrder.priority = priority != null ? priority : WorkOrderPriority.MEDIUM;
        workOrder.status = WorkOrderStatus.RECEIVED;
        workOrder.openedAt = openedAt;
        return workOrder;
    }

    public WorkOrderHistory transitionTo(WorkOrderStatus target, boolean hasApprovedEstimate,
            LocalDateTime changedAt) {
        ensureMutable();
        validateGenericTransition(target);
        ensureApprovedEstimateWhenRequired(target, hasApprovedEstimate);
        return applyStatus(target, changedAt);
    }

    public WorkOrderHistory close(BigDecimal requestedFinalValue, boolean hasApprovedEstimate,
            LocalDateTime changedAt) {
        ensureClosable();
        ensureApprovedEstimateWhenRequired(WorkOrderStatus.IN_PROGRESS, hasApprovedEstimate);
        finalValue = requestedFinalValue != null ? requestedFinalValue : estimatedValue;
        closedAt = changedAt;
        paymentStatus = PaymentStatus.PENDING;
        return applyStatus(WorkOrderStatus.COMPLETED, changedAt);
    }

    public boolean isOwnedBy(UUID customerId) {
        return customerId != null && customer != null && customerId.equals(customer.getId());
    }

    public boolean hasReservedStock() {
        return status == WorkOrderStatus.IN_PROGRESS;
    }

    /** Indica que a OS foi cancelada após uma decisão do orçamento. */
    public boolean wasCancelled() {
        return cancelledAt != null;
    }

    /** Conclui a OS após Execution confirmar a liberação decorrente da recusa do cliente. */
    public WorkOrderHistory cancelByCustomerRejection(LocalDateTime changedAt) {
        return cancelAfterReservationRelease("recusa", changedAt);
    }

    /** Conclui a OS após Execution confirmar a liberação decorrente da expiração do orçamento. */
    public WorkOrderHistory cancelByEstimateExpiration(LocalDateTime changedAt) {
        return cancelAfterReservationRelease("expiração", changedAt);
    }

    private WorkOrderHistory cancelAfterReservationRelease(String reason, LocalDateTime changedAt) {
        ensureMutable();
        if (status != WorkOrderStatus.WAITING_APPROVAL) {
            throw new InvalidWorkOrderStatusTransitionException(
                    "Only work orders WAITING_APPROVAL can be cancelled by estimate decision");
        }
        closedAt = changedAt;
        cancelledAt = changedAt;
        cancellationReason = reason;
        return applyStatus(WorkOrderStatus.COMPLETED, changedAt);
    }

    public void ensureMutable() {
        if (status == WorkOrderStatus.DELIVERED || wasCancelled() || manualReviewAt != null) {
            throw new WorkOrderLockedException();
        }
    }

    public void markUnderManualReview(String reason, LocalDateTime reviewedAt) {
        if (status != WorkOrderStatus.IN_PROGRESS || reason == null || reason.isBlank() || reviewedAt == null) {
            throw new IllegalArgumentException("A valid in-progress execution failure is required");
        }
        manualReviewReason = reason.trim();
        manualReviewAt = reviewedAt;
    }

    public void ensureClosable() {
        ensureMutable();
        if (status != WorkOrderStatus.IN_PROGRESS) {
            throw new InvalidWorkOrderStatusTransitionException(
                    "Only work orders IN_PROGRESS can be closed");
        }
    }

    private void validateGenericTransition(WorkOrderStatus target) {
        if (target == WorkOrderStatus.COMPLETED) {
            throw new InvalidWorkOrderStatusTransitionException(
                    "Use PATCH /v1/work-orders/{id}/close to complete a work order");
        }
        if (target == WorkOrderStatus.DELIVERED) {
            if (status != WorkOrderStatus.COMPLETED) {
                throw new InvalidWorkOrderStatusTransitionException(status, target);
            }
            if (paymentStatus != PaymentStatus.CONFIRMED) {
                throw new PaymentNotConfirmedException();
            }
            return;
        }
        if (target != FORWARD_TRANSITIONS.get(status)) {
            throw new InvalidWorkOrderStatusTransitionException(status, target);
        }
    }

    private void ensureApprovedEstimateWhenRequired(WorkOrderStatus target,
            boolean hasApprovedEstimate) {
        if (target == WorkOrderStatus.IN_PROGRESS && !hasApprovedEstimate) {
            throw new EstimateNotApprovedException();
        }
    }

    private WorkOrderHistory applyStatus(WorkOrderStatus target, LocalDateTime changedAt) {
        var history = new WorkOrderHistory();
        history.setWorkOrder(this);
        history.setPreviousStatus(status);
        history.setNewStatus(target);
        history.setChangedAt(changedAt);
        status = target;
        return history;
    }
}
