-- OH-046 / ADR-0032: who established each Customer. Append-only, and without the reference itself.
SET LOCAL lock_timeout = '5s';

CREATE TABLE customers.customer_profile_events (
    event_id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    customer_id UUID NOT NULL,
    action TEXT NOT NULL,
    actor_user_id UUID NOT NULL,
    correlation_id UUID NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_customer_profile_event UNIQUE (tenant_id, customer_id, action),
    CONSTRAINT ck_customer_profile_event_action CHECK (action IN ('ESTABLISHED')),
    CONSTRAINT fk_customer_profile_event_profile FOREIGN KEY (tenant_id, customer_id)
        REFERENCES customers.customer_profiles (tenant_id, customer_id)
);

CREATE FUNCTION customers.reject_customer_profile_event_mutation()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE check_violation USING MESSAGE = 'Customer profile evidence is append-only',
        CONSTRAINT = 'ck_customer_profile_event_append_only';
    RETURN NULL;
END;
$$;
CREATE TRIGGER trg_customer_profile_event_append_only BEFORE UPDATE OR DELETE ON customers.customer_profile_events
    FOR EACH ROW EXECUTE FUNCTION customers.reject_customer_profile_event_mutation();
CREATE TRIGGER trg_customer_profile_event_no_truncate BEFORE TRUNCATE ON customers.customer_profile_events
    FOR EACH STATEMENT EXECUTE FUNCTION customers.reject_customer_profile_event_mutation();
