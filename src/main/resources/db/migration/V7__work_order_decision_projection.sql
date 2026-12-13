-- Flyway roda antes do Hibernate. Em bancos novos, a projeção e work_order
-- ainda não existem; nesses casos o Hibernate cria o schema atualizado.
DO $$
BEGIN
    IF to_regclass('oficina_mecanica.work_order_estimate_projection') IS NOT NULL THEN
        ALTER TABLE oficina_mecanica.work_order_estimate_projection
            ADD COLUMN reservation_event_id UUID,
            ADD COLUMN decision_status VARCHAR(20),
            ADD COLUMN decision_event_id UUID,
            ADD COLUMN execution_event_id UUID,
            ADD CONSTRAINT ck_estimate_projection_decision_status
                CHECK (decision_status IS NULL OR decision_status IN ('SENT', 'ENQUEUED', 'RELEASED'));
    END IF;

    IF to_regclass('oficina_mecanica.work_order') IS NOT NULL THEN
        ALTER TABLE oficina_mecanica.work_order
            ADD COLUMN cancellation_reason VARCHAR(80);
    END IF;
END $$;
