ALTER TABLE sale_orders
    ADD COLUMN refunded BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN refunded_at TIMESTAMP,
    ADD COLUMN refunded_by VARCHAR(100),
    ADD COLUMN refund_shift_id BIGINT REFERENCES cashier_shifts(id);

CREATE INDEX idx_sale_orders_refunded ON sale_orders(refunded);
