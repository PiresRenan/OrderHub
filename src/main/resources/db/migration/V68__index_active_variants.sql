-- OH-046 / ADR-0032: the Customer catalog walks the ACTIVE Variants of a Tenant by identifier.
-- Outside a transaction the setting lasts for the session, so it is reset when the build ends.
SET lock_timeout = '5s';

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_catalog_product_variants_active
    ON catalog.product_variants (tenant_id, id)
    WHERE status = 'ACTIVE';

RESET lock_timeout;
