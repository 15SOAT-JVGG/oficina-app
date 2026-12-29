package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.persistence;

import java.util.List;

import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderStatus;

/** Monta as consultas HQL da fila na mesma ordem dos estágios definidos pelo domínio. */
final class OperationalQueueQuery {

    private static final String PAGE_QUERY = buildPageQuery();

    private static final String COUNT_QUERY = "SELECT workOrder.id FROM WorkOrder workOrder "
            + "LEFT JOIN workOrder.paymentProjection payment WHERE (workOrder.status in ?1 OR "
            + "(workOrder.status = " + WorkOrderStatus.class.getName() + ".COMPLETED AND "
            + "workOrder.cancelledAt IS NULL AND payment.paymentStatus in ?2))";

    private OperationalQueueQuery() {
    }

    static String pageQuery() {
        return PAGE_QUERY;
    }

    static String countQuery() {
        return COUNT_QUERY;
    }

    /**
     * O CASE reproduz a ordem dos status da fila; OS concluídas com pagamento pendente ou recusado ficam no topo.
     * O desempate usa a data de abertura e o id para manter paginação estável.
     */
    private static String buildPageQuery() {
        var query = new StringBuilder("SELECT workOrder FROM WorkOrder workOrder LEFT JOIN ")
                .append("workOrder.paymentProjection payment WHERE (workOrder.status in ?1 ")
                .append("OR (workOrder.status = ").append(WorkOrderStatus.class.getName())
                .append(".COMPLETED AND workOrder.cancelledAt IS NULL AND payment.paymentStatus in ?2)) ")
                .append("ORDER BY CASE WHEN workOrder.status = ").append(WorkOrderStatus.class.getName())
                .append(".COMPLETED THEN -1 ");
        List<WorkOrderStatus> queue = WorkOrderStatus.operationalQueue();
        for (int position = 0; position < queue.size(); position++) {
            query.append("WHEN workOrder.status = ").append(WorkOrderStatus.class.getName()).append('.')
                    .append(queue.get(position))
                    .append(" THEN ").append(position).append(' ');
        }
        return query.append("END, workOrder.openedAt ASC, workOrder.id ASC").toString();
    }
}
