-- OH-028 / ADR-0024: the Staff directory shows since when a Staff member exists. The column is
-- nullable and the default applies only to rows written from now on, so no existing row is
-- rewritten and the previous application version, which does not know the column, keeps working.
-- Existing rows take the date the evidence already holds: the CONSUMED event of the provisioning
-- intent that created the profile. A profile nobody can date stays NULL.
SET LOCAL lock_timeout = '5s';

ALTER TABLE workforce.staff_profiles
    ADD COLUMN created_at timestamp with time zone;

ALTER TABLE workforce.staff_profiles
    ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP;

UPDATE workforce.staff_profiles AS profile
SET created_at = evidence.occurred_at
FROM workforce.provisioning_events AS evidence
WHERE evidence.action = 'CONSUMED'
  AND evidence.tenant_id = profile.tenant_id
  AND evidence.staff_id = profile.staff_id
  AND profile.created_at IS NULL;
