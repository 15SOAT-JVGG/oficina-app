package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.JwtKeyPairTestResource;
import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.PostgresTestResource;

import io.quarkiverse.cucumber.CucumberQuarkusTest;
import io.quarkus.test.common.QuarkusTestResource;

@QuarkusTestResource(PostgresTestResource.class)
@QuarkusTestResource(JwtKeyPairTestResource.class)
@QuarkusTestResource(WorkOrderBddLocalStackTestResource.class)
class WorkOrderLifecycleCucumberIT extends CucumberQuarkusTest {
}
