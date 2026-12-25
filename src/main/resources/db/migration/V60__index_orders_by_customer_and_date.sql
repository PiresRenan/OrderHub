-- OH-046 / ADR-0032: a Customer's Orders are listed newest first inside one Tenant.
-- Outside a transaction the setting lasts for the session, so it is reset when the build ends.
SET lock_timeout = '5s';

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_orders_tenant_customer_created
    ON orders.orders (tenant_id, customer_id, created_at DESC, id DESC);

RESET lock_timeout;
