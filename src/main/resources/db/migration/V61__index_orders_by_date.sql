-- OH-046 / ADR-0032: the Orders a Tenant received are listed newest first.
-- Outside a transaction the setting lasts for the session, so it is reset when the build ends.
SET lock_timeout = '5s';

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_orders_tenant_created
    ON orders.orders (tenant_id, created_at DESC, id DESC);

RESET lock_timeout;
