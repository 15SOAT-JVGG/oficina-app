-- WorkOrder is created by Hibernate after Flyway on a fresh install, so this
-- projection cannot declare a physical FK without changing the bootstrap order.
CREATE TABLE oficina_mecanica.work_order_payment_projection (
    work_order_id UUID PRIMARY KEY,
    payment_status VARCHAR(20) NOT NULL CHECK (payment_status IN ('PENDING', 'CONFIRMED')),
    charge_id UUID UNIQUE,
    charge_issued_event_id UUID,
    charge_amount NUMERIC(10, 2),
    charge_currency VARCHAR(3),
    CONSTRAINT ck_work_order_payment_projection CHECK (
        (payment_status = 'PENDING' AND (charge_id IS NULL OR
            (charge_id IS NOT NULL AND charge_issued_event_id IS NOT NULL
                AND charge_amount > 0 AND charge_currency IS NOT NULL)))
        OR (payment_status = 'CONFIRMED' AND charge_id IS NOT NULL
            AND charge_issued_event_id IS NOT NULL AND charge_amount > 0 AND charge_currency IS NOT NULL)
    )
);
