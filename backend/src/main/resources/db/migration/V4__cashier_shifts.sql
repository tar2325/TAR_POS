ALTER TABLE barcode_lookup_cache ALTER COLUMN confidence TYPE INTEGER;
ALTER TABLE barcode_lookup_cache ALTER COLUMN brand TYPE VARCHAR(255);
ALTER TABLE barcode_lookup_cache ALTER COLUMN quantity TYPE VARCHAR(100);
CREATE TABLE cashier_shifts (
    id BIGSERIAL PRIMARY KEY,
    cashier VARCHAR(100) NOT NULL,
    opened_at TIMESTAMP NOT NULL,
    closed_at TIMESTAMP,
    opening NUMERIC(12,2) NOT NULL CHECK (opening >= 0),
    counted NUMERIC(12,2) CHECK (counted >= 0)
);
CREATE UNIQUE INDEX one_open_shift ON cashier_shifts(cashier) WHERE closed_at IS NULL;
ALTER TABLE sale_orders ADD COLUMN shift_id BIGINT REFERENCES cashier_shifts(id);
CREATE INDEX sale_orders_shift ON sale_orders(shift_id);
