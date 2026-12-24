-- OH-028 / ADR-0024: the grant read of one Organization scans its holders in user_id order.
-- Outside a transaction the setting lasts for the session, so it is reset when the build ends.
SET lock_timeout = '5s';

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_authorization_administrative_grants_scope
    ON access_control.administrative_grants (scope_type, scope_id, user_id);

RESET lock_timeout;
