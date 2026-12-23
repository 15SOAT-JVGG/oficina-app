package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderStatus;

@DisplayName("OperationalQueueQuery — Unit Tests")
class OperationalQueueQueryTest {

    private static final String STATUS_PREFIX = "WHEN workOrder.status = " + WorkOrderStatus.class.getName() + ".";

    @Test
    @DisplayName("inclui as ordens em atendimento e as concluídas aguardando pagamento")
    void includesActiveAndAwaitingPaymentOrders() {
        String query = OperationalQueueQuery.pageQuery();

        assertTrue(query.contains("LEFT JOIN workOrder.paymentProjection payment"));
        assertTrue(query.contains("workOrder.status in ?1"));
        assertTrue(query.contains("workOrder.status = " + WorkOrderStatus.class.getName()
                + ".COMPLETED AND workOrder.cancelledAt IS NULL"));
        assertTrue(query.contains("payment.paymentStatus in ?2"));
        assertTrue(query.contains(STATUS_PREFIX + "COMPLETED THEN -1"));
    }

    @Test
    @DisplayName("mantém a ordem operacional e a paginação estável")
    void ordersStagesAndBreaksTiesDeterministically() {
        String query = OperationalQueueQuery.pageQuery();
        int inProgress = query.indexOf(STATUS_PREFIX + "IN_PROGRESS THEN 0");
        int waitingApproval = query.indexOf(STATUS_PREFIX + "WAITING_APPROVAL THEN 1");
        int diagnosis = query.indexOf(STATUS_PREFIX + "DIAGNOSIS THEN 2");
        int received = query.indexOf(STATUS_PREFIX + "RECEIVED THEN 3");

        assertTrue(inProgress > 0);
        assertTrue(inProgress < waitingApproval);
        assertTrue(waitingApproval < diagnosis);
        assertTrue(diagnosis < received);
        assertTrue(query.endsWith("END, workOrder.openedAt ASC, workOrder.id ASC"));
    }

    @Test
    @DisplayName("usa os mesmos filtros de status e pagamento na contagem")
    void countsTheSameOperationalAndPaymentOrders() {
        String query = OperationalQueueQuery.countQuery();

        assertTrue(query.startsWith("SELECT workOrder.id FROM WorkOrder workOrder"));
        assertTrue(query.contains("LEFT JOIN workOrder.paymentProjection payment"));
        assertTrue(query.contains("workOrder.status in ?1"));
        assertTrue(query.contains("workOrder.status = " + WorkOrderStatus.class.getName()
                + ".COMPLETED AND workOrder.cancelledAt IS NULL"));
        assertTrue(query.contains("payment.paymentStatus in ?2"));
    }
}
