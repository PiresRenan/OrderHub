-- OH-046 / ADR-0032: a Customer gets a reference chosen by the Tenant and a creation date. The rule on the reference
-- is added NOT VALID, which takes only a short lock and already applies to every new or updated row; V63 validates it.
-- No application command of an earlier version inserts Customers, so no running version has to provide the column.
SET LOCAL lock_timeout = '5s';

ALTER TABLE customers.customer_profiles
    ADD COLUMN reference text,
    ADD COLUMN created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP;

UPDATE customers.customer_profiles SET reference = 'legacy-' || customer_id WHERE reference IS NULL;

ALTER TABLE customers.customer_profiles
    ADD CONSTRAINT ck_customer_profile_reference
        CHECK (reference IS NOT NULL AND reference ~ '^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$') NOT VALID;
