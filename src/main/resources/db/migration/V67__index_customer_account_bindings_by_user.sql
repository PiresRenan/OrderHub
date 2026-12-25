-- OH-046 / ADR-0032: the Customer accounts of one User are read by Tenant and User.
-- Outside a transaction the setting lasts for the session, so it is reset when the build ends.
SET lock_timeout = '5s';

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_customer_account_bindings_tenant_user
    ON customers.customer_account_bindings (tenant_id, user_id, customer_id);

RESET lock_timeout;
