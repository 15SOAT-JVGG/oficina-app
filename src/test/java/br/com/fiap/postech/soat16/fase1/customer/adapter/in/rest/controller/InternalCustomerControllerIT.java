package br.com.fiap.postech.soat16.fase1.customer.adapter.in.rest.controller;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.fiap.postech.soat16.fase1.customer.adapter.out.persistence.CustomerRepository;
import br.com.fiap.postech.soat16.fase1.customer.domain.model.Customer;
import br.com.fiap.postech.soat16.fase1.customer.domain.model.enums.DocumentType;
import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.JwtKeyPairTestResource;
import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.PostgresTestResource;

import io.quarkus.hibernate.reactive.panache.Panache;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;
import io.restassured.response.ValidatableResponse;
import io.smallrye.jwt.build.Jwt;

@QuarkusTest
@QuarkusTestResource(PostgresTestResource.class)
@QuarkusTestResource(JwtKeyPairTestResource.class)
@DisplayName("InternalCustomerController — contrato privado da Lambda de autenticação")
class InternalCustomerControllerIT {

    private static final String LOOKUP = "/internal/customers/lookup";
    private static final String REGISTERED_CPF = "39053344705";
    private static final String UNKNOWN_CPF = "11144477735";

    @Inject
    CustomerRepository customers;

    @Test
    @DisplayName("devolve somente id e situação do cliente, inclusive inativo")
    void returnsOnlyIdAndStatus() throws Throwable {
        Customer customer = new Customer();
        customer.setFirstName("Ana");
        customer.setLastName("Souza");
        customer.setEmail("ana." + UUID.randomUUID() + "@example.com");
        customer.setPhoneNumber("+5511977777777");
        customer.setDocument(REGISTERED_CPF);
        customer.setDocumentType(DocumentType.CPF);
        customer.deactivate();
        UUID id = VertxContextSupport.subscribeAndAwait(
                () -> Panache.withTransaction(() -> customers.save(customer))).getId();
        try {
            lookup("AUTH_LAMBDA", REGISTERED_CPF).statusCode(200)
                    .body("size()", equalTo(2))
                    .body("customerId", equalTo(id.toString()))
                    .body("active", equalTo(false));
        } finally {
            VertxContextSupport.subscribeAndAwait(
                    () -> Panache.withTransaction(() -> customers.deleteByCustomerId(id)));
        }
    }

    @Test
    @DisplayName("CPF sem cadastro responde 404 com código e sem repetir o documento")
    void hidesDocumentWhenNotFound() {
        lookup("AUTH_LAMBDA", UNKNOWN_CPF).statusCode(404)
                .body("code", equalTo("CUSTOMER_NOT_FOUND"))
                .body(not(containsString(UNKNOWN_CPF)));
    }

    @ParameterizedTest(name = "{0} não acessa")
    @ValueSource(strings = {"ADMIN", "MECHANIC", "CUSTOMER"})
    @DisplayName("papéis de usuário são recusados")
    void rejectsUserRoles(String role) {
        lookup(role, UNKNOWN_CPF).statusCode(403);
    }

    @Test
    @DisplayName("sem token responde 401")
    void requiresToken() {
        given().contentType("application/json").body(Map.of("document", UNKNOWN_CPF))
                .when().post(LOOKUP).then().statusCode(401);
    }

    private static ValidatableResponse lookup(String role, String document) {
        String token = Jwt.issuer("oficina-api").subject("customer-auth").groups(Set.of(role))
                .expiresIn(Duration.ofMinutes(1)).sign();
        return given().auth().oauth2(token).contentType("application/json").body(Map.of("document", document))
                .when().post(LOOKUP).then();
    }
}
