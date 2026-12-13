DO $$
BEGIN
    IF to_regclass('oficina_mecanica.work_order_estimate_projection') IS NOT NULL THEN
        ALTER TABLE oficina_mecanica.work_order_estimate_projection
            DROP CONSTRAINT ck_estimate_projection_decision_status,
            ADD CONSTRAINT ck_estimate_projection_decision_status
                CHECK (decision_status IS NULL OR decision_status IN ('SENT', 'ENQUEUED', 'RELEASED', 'MANUAL_REVIEW'));
    END IF;

    IF to_regclass('oficina_mecanica.work_order') IS NOT NULL THEN
        ALTER TABLE oficina_mecanica.work_order
            ADD COLUMN manual_review_reason TEXT,
            ADD COLUMN manual_review_at TIMESTAMPTZ,
            ADD CONSTRAINT ck_work_order_manual_review
                CHECK ((manual_review_reason IS NULL) = (manual_review_at IS NULL));
    END IF;
END $$;
