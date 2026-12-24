-- #68 / OH-034: credential digests, request fingerprints and idempotency-key digests move
-- from 32 bytes (64 hex characters) to 48 bytes (96 hex characters). Each of the eight
-- length checks is replaced by one that accepts both sizes, so the previous application
-- version keeps writing the old size during a rollout and every existing row stays valid.
-- No row changes. The new checks are added NOT VALID, which takes only a short lock and
-- already applies to every new or updated row; V49 validates them in a separate transaction
-- so a scan of a large table does not hold the lock of this swap.
-- Dropping the old size is left for after the 1.0.0 release.
SET LOCAL lock_timeout = '5s';

ALTER TABLE customers.account_link_proofs
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_customer_link_proof_digest,
    ADD CONSTRAINT ck_customer_link_proof_digest
        CHECK (octet_length(credential_digest) IN (32, 48)) NOT VALID;

ALTER TABLE users.external_identity_link_proofs
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_external_identity_link_digest,
    ADD CONSTRAINT ck_external_identity_link_digest
        CHECK (octet_length(credential_digest) IN (32, 48)) NOT VALID;

ALTER TABLE workforce.staff_provisioning_intents
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_workforce_provisioning_intent_secret_digest_length,
    ADD CONSTRAINT ck_workforce_provisioning_intent_secret_digest_length
        CHECK (octet_length(secret_digest) IN (32, 48)) NOT VALID,
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_workforce_provisioning_intent_fingerprint_length,
    ADD CONSTRAINT ck_workforce_provisioning_intent_fingerprint_length
        CHECK (octet_length(request_fingerprint) IN (32, 48)) NOT VALID;

ALTER TABLE orders.order_request_idempotency
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_order_request_idempotency_key_digest_length,
    ADD CONSTRAINT ck_order_request_idempotency_key_digest_length
        CHECK (octet_length(key_digest) IN (32, 48)) NOT VALID,
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_order_request_idempotency_request_fingerprint_length,
    ADD CONSTRAINT ck_order_request_idempotency_request_fingerprint_length
        CHECK (octet_length(request_fingerprint) IN (32, 48)) NOT VALID;

-- The text fingerprint carries its version: 1 is 64 hex characters, 2 is 96.
ALTER TABLE inventory.movements
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_inventory_movement_fingerprint,
    ADD CONSTRAINT ck_inventory_movement_fingerprint
        CHECK (
            (fingerprint_version = 1 AND fingerprint ~ '^[0-9a-f]{64}$')
            OR (fingerprint_version = 2 AND fingerprint ~ '^[0-9a-f]{96}$')
        ) NOT VALID;

ALTER TABLE bootstrap.first_operator_ceremony
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_bootstrap_first_operator_ceremony_fingerprint,
    ADD CONSTRAINT ck_bootstrap_first_operator_ceremony_fingerprint
        CHECK (request_fingerprint ~ '^([0-9a-f]{64}|[0-9a-f]{96})$') NOT VALID;
