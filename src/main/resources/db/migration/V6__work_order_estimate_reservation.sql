-- Estado da reserva fica separado do resultado do orçamento: Billing continua dono dos preços.
-- Bancos baselined depois da remoção do catálogo podem não ter o journal/projection da V4.
DO $$
BEGIN
    IF to_regclass('oficina_mecanica.work_order_estimate_projection') IS NOT NULL THEN
        ALTER TABLE oficina_mecanica.work_order_estimate_projection
            ADD COLUMN estimate_created_event_id UUID,
            ADD COLUMN reservation_status VARCHAR(20),
            ADD COLUMN reservation_request_event_id UUID,
            ADD COLUMN reservation_failure_code TEXT,
            ADD COLUMN reservation_failure_message TEXT;

        ALTER TABLE oficina_mecanica.work_order_estimate_projection
            ADD CONSTRAINT ck_estimate_projection_reservation_status
                CHECK (reservation_status IS NULL OR reservation_status IN ('REQUESTED', 'RESERVED', 'FAILED')),
            ADD CONSTRAINT ck_estimate_projection_reservation_failure
                CHECK (COALESCE(
                    (reservation_status = 'FAILED' AND reservation_failure_code IS NOT NULL
                        AND reservation_failure_message IS NOT NULL)
                    OR (reservation_status IS DISTINCT FROM 'FAILED' AND reservation_failure_code IS NULL
                        AND reservation_failure_message IS NULL)
                    OR reservation_status IS NULL,
                    false
                ));
    END IF;
END $$;
