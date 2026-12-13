package br.com.fiap.postech.soat16.fase1.workorder.application.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.customer.domain.model.Customer;
import br.com.fiap.postech.soat16.fase1.vehicle.domain.model.Vehicle;
import br.com.fiap.postech.soat16.fase1.worker.domain.model.Worker;
import br.com.fiap.postech.soat16.fase1.workorder.application.result.WorkOrderResult;
import br.com.fiap.postech.soat16.fase1.workorder.application.result.WorkOrderTrackingResult;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.WorkOrder;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderPriority;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderStatus;

@DisplayName("WorkOrderMapper — Unit Tests")
class WorkOrderMapperTest {

    private final WorkOrderMapper mapper = new WorkOrderMapper() { };

    @Nested
    @DisplayName("toResponse")
    class ToResponse {

        @Test
        @DisplayName("should map all fields from entity to response")
        void shouldMapEntityToResponse() {
            UUID id = UUID.randomUUID();
            UUID customerId = UUID.randomUUID();
            UUID vehicleId = UUID.randomUUID();
            Customer customer = new Customer();
            customer.setId(customerId);
            Vehicle vehicle = new Vehicle();
            vehicle.setId(vehicleId);

            WorkOrder entity = new WorkOrder();
            entity.setId(id);
            entity.setCustomer(customer);
            entity.setVehicle(vehicle);
            entity.setDescription("Troca de pastilhas de freio");
            entity.setPriority(WorkOrderPriority.HIGH);
            entity.setStatus(WorkOrderStatus.RECEIVED);

            WorkOrderResult result = mapper.toResult(entity);

            assertNotNull(result);
            assertEquals(id, result.workOrderId());
            assertEquals(customerId, result.customerId());
            assertEquals(vehicleId, result.vehicleId());
            assertEquals("Troca de pastilhas de freio", result.description());
            assertEquals(WorkOrderPriority.HIGH, result.priority());
            assertEquals(WorkOrderStatus.RECEIVED, result.status());
        }

        @Test
        void mapsAssignedWorkerAndReturnsNullForMissingOrder() {
            UUID workerId = UUID.randomUUID();
            WorkOrder entity = new WorkOrder();
            entity.setCustomer(new Customer());
            entity.setVehicle(new Vehicle());
            Worker worker = new Worker();
            worker.setId(workerId);
            entity.setAssignedWorker(worker);

            assertEquals(workerId, mapper.toResult(entity).assignedWorkerId());
            assertNull(mapper.toResult(null));
        }
    }

    @Nested
    @DisplayName("toTrackingResult")
    class ToTrackingResult {
        @Test
        void mapsPublicTrackingFieldsAndHandlesMissingOrder() {
            UUID id = UUID.randomUUID();
            var openedAt = java.time.LocalDateTime.of(2026, 12, 1, 10, 0);
            var closedAt = openedAt.plusHours(2);
            WorkOrder entity = new WorkOrder();
            entity.setId(id);
            entity.setStatus(WorkOrderStatus.COMPLETED);
            entity.setOpenedAt(openedAt);
            entity.setClosedAt(closedAt);

            WorkOrderTrackingResult result = mapper.toTrackingResult(entity);

            assertNotNull(result);
            assertEquals(id, result.workOrderId());
            assertEquals(WorkOrderStatus.COMPLETED, result.status());
            assertEquals(openedAt, result.openedAt());
            assertEquals(closedAt, result.closedAt());
            assertNull(result.cancelledAt());
            assertNull(mapper.toTrackingResult(null));
        }
    }

}
