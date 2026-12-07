package br.com.fiap.postech.soat16.fase1.workorder.application.result;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.PaymentStatus;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderPriority;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderStatus;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.integration.EstimateProjection;

public record WorkOrderResult(
        UUID workOrderId,
        UUID customerId,
        UUID vehicleId,
        String description,
        WorkOrderPriority priority,
        WorkOrderStatus status,
        LocalDateTime openedAt,
        LocalDateTime closedAt,
        LocalDateTime cancelledAt,
        BigDecimal estimatedValue,
        BigDecimal finalValue,
        UUID assignedWorkerId,
        EstimateProjection.Status estimateProgress,
        String estimateFailureReason,
        String cancellationReason,
        PaymentStatus paymentStatus,
        UUID chargeId,
        BigDecimal chargeAmount,
        String chargeCurrency,
        String manualReviewReason,
        LocalDateTime manualReviewAt
) {
    public WorkOrderResult(UUID workOrderId, UUID customerId, UUID vehicleId, String description,
            WorkOrderPriority priority, WorkOrderStatus status, LocalDateTime openedAt, LocalDateTime closedAt,
            LocalDateTime cancelledAt, BigDecimal estimatedValue, BigDecimal finalValue, UUID assignedWorkerId) {
        this(workOrderId, customerId, vehicleId, description, priority, status, openedAt, closedAt, cancelledAt,
                estimatedValue, finalValue, assignedWorkerId, null, null, null, null, null, null, null, null, null);
    }

    public WorkOrderResult(UUID workOrderId, UUID customerId, UUID vehicleId, String description,
            WorkOrderPriority priority, WorkOrderStatus status, LocalDateTime openedAt, LocalDateTime closedAt,
            LocalDateTime cancelledAt, BigDecimal estimatedValue, BigDecimal finalValue, UUID assignedWorkerId,
            EstimateProjection.Status estimateProgress, String estimateFailureReason, String cancellationReason,
            PaymentStatus paymentStatus, UUID chargeId, BigDecimal chargeAmount, String chargeCurrency) {
        this(workOrderId, customerId, vehicleId, description, priority, status, openedAt, closedAt, cancelledAt,
                estimatedValue, finalValue, assignedWorkerId, estimateProgress, estimateFailureReason,
                cancellationReason, paymentStatus, chargeId, chargeAmount, chargeCurrency, null, null);
    }

    public WorkOrderResult withEstimateProgress(EstimateProjection.Status progress, String reason) {
        return new WorkOrderResult(workOrderId, customerId, vehicleId, description, priority, status, openedAt,
                closedAt, cancelledAt, estimatedValue, finalValue, assignedWorkerId, progress, reason,
                cancellationReason, paymentStatus, chargeId, chargeAmount, chargeCurrency, manualReviewReason,
                manualReviewAt);
    }

    public WorkOrderResult withCancellationReason(String reason) {
        return new WorkOrderResult(workOrderId, customerId, vehicleId, description, priority, status, openedAt,
                closedAt, cancelledAt, estimatedValue, finalValue, assignedWorkerId, estimateProgress,
                estimateFailureReason, reason, paymentStatus, chargeId, chargeAmount, chargeCurrency,
                manualReviewReason, manualReviewAt);
    }
}
