-- OH-046 / ADR-0032: an Order keeps its date and, when the caller states one, its price. The
-- default is stable, so no row is rewritten; Orders written before this migration carry its
-- time. The price columns are nullable, so the previous application version keeps writing. The
-- checks are added NOT VALID and V59 validates them in a separate transaction.
SET LOCAL lock_timeout = '5s';

ALTER TABLE orders.orders
    ADD COLUMN created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN currency_code text,
    ADD COLUMN total_minor_units bigint,
    ADD CONSTRAINT ck_orders_currency_code
        CHECK (currency_code ~ '^[A-Z]{3}$') NOT VALID,
    ADD CONSTRAINT ck_orders_price_presence
        CHECK ((currency_code IS NULL) = (total_minor_units IS NULL)) NOT VALID,
    ADD CONSTRAINT ck_orders_total_minor_units
        CHECK (total_minor_units BETWEEN 0 AND 9007199254740991) NOT VALID;

ALTER TABLE orders.order_items
    ADD COLUMN unit_price_minor_units bigint,
    ADD CONSTRAINT ck_order_items_unit_price_minor_units
        CHECK (unit_price_minor_units BETWEEN 0 AND 9007199254740991) NOT VALID;
