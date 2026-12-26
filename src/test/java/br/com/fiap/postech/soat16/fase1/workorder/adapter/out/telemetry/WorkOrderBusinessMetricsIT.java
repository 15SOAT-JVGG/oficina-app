package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.telemetry;

import static org.junit.jupiter.api.Assertions.assertFalse;

import jakarta.inject.Inject;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.JwtKeyPairTestResource;
import br.com.fiap.postech.soat16.fase1.shared.test.infrastructure.PostgresTestResource;

import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.vertx.VertxContextSupport;

@QuarkusTest
@QuarkusTestResource(PostgresTestResource.class)
@QuarkusTestResource(JwtKeyPairTestResource.class)
@DisplayName("WorkOrderBusinessMetrics — consulta contra o schema real")
class WorkOrderBusinessMetricsIT {

    @Inject
    WorkOrderBusinessMetrics metrics;
    @Inject
    MeterRegistry registry;

    @ParameterizedTest
    @ValueSource(strings = {"waiting_customer", "waiting_payment", "payment_declined", "manual_review"})
    @DisplayName("publica um valor para cada estado da Saga")
    void publishesEverySagaState(String state) throws Throwable {
        VertxContextSupport.subscribeAndAwait(metrics::refresh);

        assertFalse(Double.isNaN(registry.get("workshop.saga.orders").tag("state", state).gauge().value()));
    }
}
