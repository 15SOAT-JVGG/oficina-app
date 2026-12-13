package br.com.fiap.postech.soat16.fase1.workorder.application.result;

import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderStatus;

class WorkOrderResultTest {
    @Test
    void compatibilityConstructorDefaultsExecutionReviewFields() {
        var result = new WorkOrderResult(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "description", null,
                WorkOrderStatus.RECEIVED, null, null, null, null, null, null, null, null, null, null, null, null, null);

        assertNull(result.manualReviewReason());
        assertNull(result.manualReviewAt());
    }
}
