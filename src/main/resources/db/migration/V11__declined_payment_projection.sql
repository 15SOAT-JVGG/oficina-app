ALTER TABLE oficina_mecanica.work_order_payment_projection
    DROP CONSTRAINT work_order_payment_projection_payment_status_check,
    DROP CONSTRAINT ck_work_order_payment_projection,
    ADD CONSTRAINT ck_work_order_payment_projection_status
        CHECK (payment_status IN ('PENDING', 'CONFIRMED', 'DECLINED')),
    ADD CONSTRAINT ck_work_order_payment_projection CHECK (
        (payment_status = 'PENDING' AND charge_id IS NULL)
        OR (charge_id IS NOT NULL AND charge_issued_event_id IS NOT NULL
            AND charge_amount > 0 AND charge_currency IS NOT NULL)
    );
