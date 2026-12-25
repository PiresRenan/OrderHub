-- OH-046 / ADR-0032: a reference names one Customer inside its Tenant.
-- Outside a transaction the setting lasts for the session, so it is reset when the build ends.
SET lock_timeout = '5s';

CREATE UNIQUE INDEX CONCURRENTLY IF NOT EXISTS uq_customer_profile_reference
    ON customers.customer_profiles (tenant_id, reference);

RESET lock_timeout;
