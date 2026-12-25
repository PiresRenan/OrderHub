-- OH-046 / ADR-0032: validates the checks that V58 added NOT VALID, while writes continue.
SET LOCAL lock_timeout = '5s';

ALTER TABLE orders.orders VALIDATE CONSTRAINT ck_orders_currency_code;
ALTER TABLE orders.orders VALIDATE CONSTRAINT ck_orders_price_presence;
ALTER TABLE orders.orders VALIDATE CONSTRAINT ck_orders_total_minor_units;
ALTER TABLE orders.order_items VALIDATE CONSTRAINT ck_order_items_unit_price_minor_units;
