package br.com.fiap.postech.soat16.fase1.workorder.adapter.in.rest.controller;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import jakarta.inject.Inject;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.customer.adapter.out.persistence.CustomerRepository;
import br.com.fiap.postech.soat16.fase1.customer.domain.model.Customer;
import br.com.fiap.postech.soat16.fase1.customer.domain.model.enums.DocumentType;
import br.com.fiap.postech.soat16.fase1.shared.adapter.in.rest.dto.ApiErrorResponseDto;
import br.com.fiap.postech.soat16.fase1.shared.adapter.in.rest.pagination.PageableResponseDto;
import br.com.fiap.postech.soat16.fase1.shared.domain.exception.ErrorType;
import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.JwtKeyPairTestResource;
import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.PostgresTestResource;
import br.com.fiap.postech.soat16.fase1.vehicle.adapter.out.persistence.VehicleRepository;
import br.com.fiap.postech.soat16.fase1.vehicle.domain.model.Vehicle;
import br.com.fiap.postech.soat16.fase1.vehicle.domain.model.enums.VehicleType;
import br.com.fiap.postech.soat16.fase1.workorder.adapter.in.rest.dto.response.OpenedWorkOrderResponseDto;
import br.com.fiap.postech.soat16.fase1.workorder.adapter.in.rest.dto.response.WorkOrderResponseDto;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.WorkOrderStatus;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.restassured.common.mapper.TypeRef;
import io.restassured.specification.RequestSpecification;
import io.smallrye.jwt.build.Jwt;
import io.smallrye.mutiny.Uni;

/**
 * O token do cliente é assinado aqui com o mesmo formato que a função de autenticação por CPF
 * emite: {@code sub} com o id do cliente e o grupo {@code CUSTOMER}. É esse contrato que a API
 * precisa honrar, independentemente de quem assinou.
 */
@QuarkusTest
@QuarkusTestResource(PostgresTestResource.class)
@QuarkusTestResource(JwtKeyPairTestResource.class)
@DisplayName("CustomerWorkOrderController — Integration Tests (HTTP)")
class CustomerWorkOrderControllerIT {

    private static final String MY_WORK_ORDERS_PATH = "/v1/me/work-orders";
    private static final String WORK_ORDERS_PATH = "/v1/work-orders";
    private static final AtomicInteger PLATE_COUNTER = new AtomicInteger(5_000);

    @Inject
    CustomerRepository customerRepository;

    @Inject
    VehicleRepository vehicleRepository;

    private static String staffToken(String role) {
        return Jwt.issuer("oficina-api")
                .upn("integration-test-staff")
                .groups(Set.of(role))
                .expiresIn(Duration.ofHours(1))
                .sign();
    }

    private static String customerToken(UUID customerId) {
        return Jwt.issuer("oficina-api")
                .subject(customerId.toString())
                .groups(Set.of("CUSTOMER"))
                .expiresIn(Duration.ofHours(1))
                .sign();
    }

    private static RequestSpecification asAdmin() {
        return given().header("Authorization", "Bearer " + staffToken("ADMIN"));
    }

    private static RequestSpecification asCustomer(UUID customerId) {
        return given().header("Authorization", "Bearer " + customerToken(customerId));
    }

    private <T> T persistInTransaction(Supplier<Uni<T>> action) {
        try {
            return VertxContextSupport.subscribeAndAwait(() -> Panache.withTransaction(action));
        } catch (Throwable e) {
            throw new IllegalStateException("Falha ao preparar dados de teste", e);
        }
    }

    private UUID seedCustomer() {
        Customer customer = new Customer();
        customer.setFirstName("Ana");
        customer.setLastName("Souza");
        customer.setEmail("ana." + UUID.randomUUID() + "@example.com");
        customer.setPhoneNumber("+5511977777777");
        customer.setDocument("DOC-" + UUID.randomUUID());
        customer.setDocumentType(DocumentType.CPF);
        return persistInTransaction(() -> customerRepository.save(customer)).getId();
    }

    private UUID seedVehicle() {
        Vehicle vehicle = new Vehicle();
        vehicle.setLicensePlate("CPF" + String.format("%04d", PLATE_COUNTER.incrementAndGet() % 10_000));
        vehicle.setManufacturer("VW");
        vehicle.setModel("Gol");
        vehicle.setColor("Prata");
        vehicle.setYear(2019);
        vehicle.setKmDriven(80_000L);
        vehicle.setType(VehicleType.CAR);
        return persistInTransaction(() -> vehicleRepository.save(vehicle)).getId();
    }


    private UUID openWorkOrder(UUID customerId) {
        String body = """
                {"customerId":"%s","vehicleId":"%s","description":"Barulho ao frear"}
                """.formatted(customerId, seedVehicle());
        return asAdmin()
                .contentType("application/json")
                .body(body)
        .when()
                .post(WORK_ORDERS_PATH)
        .then()
                .statusCode(201)
                .extract().as(OpenedWorkOrderResponseDto.class)
                .workOrder().workOrderId();
    }

    /**
     * Leva a ordem ao ponto em que o cliente decide: diagnóstico e orçamento enviado, com a peça
     * reservada.
     */

    @Nested
    @DisplayName("Autenticação e autorização")
    class Authorization {

        @Test
        @DisplayName("deve retornar 401 sem token")
        void shouldReturn401WithoutToken() {
            given()
            .when()
                .get(MY_WORK_ORDERS_PATH)
            .then()
                .statusCode(401);
        }

        @Test
        @DisplayName("deve retornar 403 ao funcionário nas rotas do cliente")
        void shouldReturn403ToStaffOnCustomerRoutes() {
            asAdmin()
            .when()
                .get(MY_WORK_ORDERS_PATH)
            .then()
                .statusCode(403);
        }

        @Test
        @DisplayName("deve retornar 403 ao cliente nas rotas administrativas")
        void shouldReturn403ToCustomerOnAdminRoutes() {
            asCustomer(seedCustomer())
            .when()
                .get(WORK_ORDERS_PATH)
            .then()
                .statusCode(403);
        }

        @Test
        @DisplayName("deve retornar 403 ao token de cliente cujo sub não é um id")
        void shouldReturn403WhenSubjectIsNotCustomerId() {
            String token = Jwt.issuer("oficina-api")
                    .subject("52998224725")
                    .groups(Set.of("CUSTOMER"))
                    .expiresIn(Duration.ofHours(1))
                    .sign();

            given()
                .header("Authorization", "Bearer " + token)
            .when()
                .get(MY_WORK_ORDERS_PATH)
            .then()
                .statusCode(403);
        }
    }

    @Nested
    @DisplayName("Consulta das próprias ordens")
    class Queries {

        @Test
        @DisplayName("deve listar só as ordens do cliente autenticado")
        void shouldListOnlyOwnWorkOrders() {
            UUID customerId = seedCustomer();
            UUID ownWorkOrder = openWorkOrder(customerId);
            openWorkOrder(seedCustomer());

            PageableResponseDto<WorkOrderResponseDto> page = asCustomer(customerId)
            .when()
                .get(MY_WORK_ORDERS_PATH)
            .then()
                .statusCode(200)
                .extract().as(new TypeRef<>() { });

            assertEquals(1, page.content().size());
            assertEquals(ownWorkOrder, page.content().getFirst().workOrderId());
            assertEquals(customerId, page.content().getFirst().customerId());
            assertEquals(1L, page.pagination().totalElements());
        }

        @Test
        @DisplayName("deve detalhar a própria ordem")
        void shouldReturnOwnWorkOrder() {
            UUID customerId = seedCustomer();
            UUID workOrderId = openWorkOrder(customerId);

            WorkOrderResponseDto workOrder = asCustomer(customerId)
            .when()
                .get(MY_WORK_ORDERS_PATH + "/" + workOrderId)
            .then()
                .statusCode(200)
                .extract().as(WorkOrderResponseDto.class);

            assertEquals(workOrderId, workOrder.workOrderId());
            assertEquals(WorkOrderStatus.RECEIVED, workOrder.status());
        }

        @Test
        @DisplayName("deve expor cobrança pendente no canal do cliente")
        void shouldExposePendingChargeOnCustomerChannel() {
            UUID customerId = seedCustomer();
            UUID workOrderId = openWorkOrder(customerId);
            UUID chargeId = UUID.randomUUID();
            persistInTransaction(() -> Panache.getSession().flatMap(session -> session.createNativeQuery("""
                    UPDATE oficina_mecanica.work_order SET status = 'COMPLETED',
                        closed_at = opened_at, final_value = 125.50
                    WHERE work_order_id = :workOrderId
                    """).setParameter("workOrderId", workOrderId).executeUpdate()
                    .chain(() -> session.createNativeQuery("""
                            INSERT INTO oficina_mecanica.work_order_payment_projection
                                (work_order_id, payment_status, charge_id, charge_issued_event_id,
                                 charge_amount, charge_currency)
                            VALUES (:workOrderId, 'PENDING', :chargeId, :issuedEventId, 125.50, 'BRL')
                            """).setParameter("chargeId", chargeId).setParameter("issuedEventId", UUID.randomUUID())
                            .setParameter("workOrderId", workOrderId).executeUpdate())));

            WorkOrderResponseDto workOrder = asCustomer(customerId).when()
                    .get(MY_WORK_ORDERS_PATH + "/" + workOrderId)
                    .then().statusCode(200).extract().as(WorkOrderResponseDto.class);

            assertEquals(WorkOrderStatus.COMPLETED, workOrder.status());
            assertEquals(br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.PaymentStatus.PENDING,
                    workOrder.paymentStatus());
            assertEquals(chargeId, workOrder.chargeId());
            assertEquals(new java.math.BigDecimal("125.50"), workOrder.chargeAmount());
            assertEquals("BRL", workOrder.chargeCurrency());
        }

        @Test
        @DisplayName("deve responder 404 à ordem de outro cliente, sem revelar que ela existe")
        void shouldReturn404ForWorkOrderOfAnotherCustomer() {
            UUID workOrderId = openWorkOrder(seedCustomer());

            ApiErrorResponseDto error = asCustomer(seedCustomer())
            .when()
                .get(MY_WORK_ORDERS_PATH + "/" + workOrderId)
            .then()
                .statusCode(404)
                .extract().as(ApiErrorResponseDto.class);

            assertEquals(ErrorType.NOT_FOUND, error.type());
            assertEquals("WORK_ORDER_NOT_FOUND", error.code());
        }
    }

}
