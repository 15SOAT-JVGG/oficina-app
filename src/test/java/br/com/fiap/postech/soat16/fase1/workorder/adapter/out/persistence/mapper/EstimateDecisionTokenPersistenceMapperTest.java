package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.persistence.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import br.com.fiap.postech.soat16.fase1.workorder.adapter.out.persistence.entity.EstimateDecisionTokenJpaEntity;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.EstimateDecisionToken;
import br.com.fiap.postech.soat16.fase1.workorder.domain.model.enums.EstimateDecision;

class EstimateDecisionTokenPersistenceMapperTest {
    @Test
    void roundTripsDecisionTokenIncludingConsumptionState() {
        UUID id = UUID.randomUUID();
        UUID workOrderId = UUID.randomUUID();
        UUID estimateId = UUID.randomUUID();
        LocalDateTime issuedAt = LocalDateTime.of(2026, 12, 1, 10, 0);
        LocalDateTime expiresAt = issuedAt.plusDays(7);
        LocalDateTime consumedAt = issuedAt.plusDays(1);
        var token = new EstimateDecisionToken(id, workOrderId, estimateId, EstimateDecision.APPROVE,
                issuedAt, expiresAt, consumedAt);

        EstimateDecisionTokenJpaEntity entity = EstimateDecisionTokenPersistenceMapper.toJpaEntity(token);
        var mapped = EstimateDecisionTokenPersistenceMapper.toDomain(entity);

        assertEquals(id, entity.getId());
        assertEquals(workOrderId, entity.getWorkOrderId());
        assertEquals(estimateId, entity.getEstimateId());
        assertEquals(EstimateDecision.APPROVE, entity.getDecision());
        assertEquals(issuedAt, entity.getIssuedAt());
        assertEquals(expiresAt, entity.getExpiresAt());
        assertEquals(consumedAt, entity.getConsumedAt());
        assertEquals(token, mapped);
    }

    @Test
    void copiesLifecycleStateWithoutChangingIdentityAndMapsNulls() {
        var target = new EstimateDecisionTokenJpaEntity();
        UUID id = UUID.randomUUID();
        target.setId(id);
        var source = new EstimateDecisionToken();
        source.setDecision(EstimateDecision.REJECT);
        source.setExpiresAt(LocalDateTime.of(2026, 12, 8, 10, 0));
        source.setConsumedAt(LocalDateTime.of(2026, 12, 2, 10, 0));

        EstimateDecisionTokenPersistenceMapper.copyState(source, target);

        assertEquals(id, target.getId());
        assertEquals(EstimateDecision.REJECT, target.getDecision());
        assertEquals(source.getExpiresAt(), target.getExpiresAt());
        assertEquals(source.getConsumedAt(), target.getConsumedAt());
        assertNull(EstimateDecisionTokenPersistenceMapper.toDomain(null));
        assertNull(EstimateDecisionTokenPersistenceMapper.toJpaEntity(null));
    }
}
