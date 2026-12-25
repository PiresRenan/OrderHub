-- OH-047 / ADR-0033: the purge of expired proofs takes the oldest first.
-- Outside a transaction the setting lasts for the session, so it is reset when the build ends.
SET lock_timeout = '5s';

CREATE INDEX CONCURRENTLY IF NOT EXISTS ix_external_identity_link_proofs_expiry
    ON users.external_identity_link_proofs (expires_at);

RESET lock_timeout;
