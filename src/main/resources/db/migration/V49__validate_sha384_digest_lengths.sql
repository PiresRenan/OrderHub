-- #68 / OH-034: validates the eight checks that V48 added NOT VALID. VALIDATE CONSTRAINT
-- scans the table while concurrent writes continue, and it runs in its own transaction.
-- Every existing row already satisfies the checks (32-byte and 64-character values pass),
-- so nothing is rewritten.
SET LOCAL lock_timeout = '5s';

ALTER TABLE customers.account_link_proofs VALIDATE CONSTRAINT ck_customer_link_proof_digest;
ALTER TABLE users.external_identity_link_proofs VALIDATE CONSTRAINT ck_external_identity_link_digest;
ALTER TABLE workforce.staff_provisioning_intents
    VALIDATE CONSTRAINT ck_workforce_provisioning_intent_secret_digest_length;
ALTER TABLE workforce.staff_provisioning_intents
    VALIDATE CONSTRAINT ck_workforce_provisioning_intent_fingerprint_length;
ALTER TABLE orders.order_request_idempotency VALIDATE CONSTRAINT ck_order_request_idempotency_key_digest_length;
ALTER TABLE orders.order_request_idempotency
    VALIDATE CONSTRAINT ck_order_request_idempotency_request_fingerprint_length;
ALTER TABLE inventory.movements VALIDATE CONSTRAINT ck_inventory_movement_fingerprint;
ALTER TABLE bootstrap.first_operator_ceremony VALIDATE CONSTRAINT ck_bootstrap_first_operator_ceremony_fingerprint;
