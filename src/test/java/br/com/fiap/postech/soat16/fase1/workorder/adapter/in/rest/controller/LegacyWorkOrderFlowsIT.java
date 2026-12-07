package br.com.fiap.postech.soat16.fase1.workorder.adapter.in.rest.controller;

import static io.restassured.RestAssured.given;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.JwtKeyPairTestResource;
import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.PostgresTestResource;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.jwt.build.Jwt;

@QuarkusTest
@QuarkusTestResource(PostgresTestResource.class)
@QuarkusTestResource(JwtKeyPairTestResource.class)
class LegacyWorkOrderFlowsIT {
    @Test
    void estimateSubmissionRequiresAnExistingWorkOrder() {
        String admin = token("ADMIN");
        String order = UUID.randomUUID().toString();
        String base = "/v1/work-orders/" + order;
        given().auth().oauth2(admin).contentType("application/json")
                .body("{\"items\":[{\"partId\":\"" + UUID.randomUUID() + "\",\"quantity\":1}]}")
                .when().post(base + "/estimate").then().statusCode(404);
        given().auth().oauth2(admin).contentType("application/json").body("{\"description\":\"Reparo\",\"price\":10}")
                .when().post(base + "/services").then().statusCode(404);
        given().auth().oauth2(admin).contentType("application/json").body("{}")
                .when().patch(base + "/close").then().statusCode(404);
        for (String status : List.of("WAITING_APPROVAL", "IN_PROGRESS")) {
            given().auth().oauth2(admin).contentType("application/json").body("{\"status\":\"" + status + "\"}")
                    .when().patch(base + "/status").then().statusCode(503);
        }
        for (String status : List.of("DELIVERED")) {
            given().auth().oauth2(admin).contentType("application/json").body("{\"status\":\"" + status + "\"}")
                    .when().patch(base + "/status").then().statusCode(404);
        }
        given().auth().oauth2(admin).contentType("application/json").body("{\"status\":\"COMPLETED\"}")
                .when().patch(base + "/status").then().statusCode(422);
        given().auth().oauth2(admin).contentType("application/json").body("{\"status\":\"DIAGNOSIS\"}")
                .when().patch(base + "/status").then().statusCode(404);
    }

    private String token(String role) {
        return Jwt.issuer("oficina-api").upn("legacy-test").subject(UUID.randomUUID().toString())
                .groups(Set.of(role)).expiresIn(Duration.ofHours(1)).sign();
    }
}
