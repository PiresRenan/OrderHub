-- OH-028 / ADR-0024: the open-invitation read scans one Tenant's intents that are neither
-- consumed nor cancelled, in intent_id order. Expired rows are filtered after the scan.
-- Outside a transaction the setting lasts for the session, so it is reset when the build ends.
SET lock_timeout = '5s';

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_workforce_provisioning_intents_open
    ON workforce.staff_provisioning_intents (tenant_id, intent_id)
    WHERE consumed_at IS NULL AND cancelled_at IS NULL;

RESET lock_timeout;
