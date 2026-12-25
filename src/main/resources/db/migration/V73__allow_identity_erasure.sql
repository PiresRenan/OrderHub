-- OH-047 / ADR-0033: the pair of a binding may change once, to urn:orderhub:erased and the binding identifier, and
-- never back. The ERASED evidence has a table of its own, so no rule of the existing evidence has to be dropped.
SET LOCAL lock_timeout = '5s';

CREATE OR REPLACE FUNCTION users.preserve_external_identity_owner()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF (NEW.user_id, NEW.binding_id) IS DISTINCT FROM (OLD.user_id, OLD.binding_id)
       OR (OLD.issuer = 'urn:orderhub:erased'
           AND (NEW.issuer, NEW.subject, NEW.active) IS DISTINCT FROM (OLD.issuer, OLD.subject, OLD.active))
       OR ((NEW.issuer, NEW.subject) IS DISTINCT FROM (OLD.issuer, OLD.subject)
           AND (NEW.issuer <> 'urn:orderhub:erased' OR NEW.subject <> OLD.binding_id::text OR NEW.active)) THEN
        RAISE check_violation USING MESSAGE = 'External identity ownership is immutable',
            CONSTRAINT = 'ck_external_identity_owner_immutable';
    END IF;
    RETURN NEW;
END;
$$;

-- One row per erased person, with internal identifiers only. The application account gets no privilege on it.
CREATE TABLE users.person_erasure_events (
    event_id uuid NOT NULL,
    user_id uuid NOT NULL,
    action text NOT NULL,
    correlation_id uuid NOT NULL,
    occurred_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_person_erasure_events PRIMARY KEY (event_id),
    CONSTRAINT uq_person_erasure_events_user UNIQUE (user_id),
    CONSTRAINT ck_person_erasure_events_action CHECK (action = 'ERASED')
);
CREATE TRIGGER trg_person_erasure_event_append_only BEFORE UPDATE OR DELETE ON users.person_erasure_events
    FOR EACH ROW EXECUTE FUNCTION users.reject_external_identity_event_mutation();
CREATE TRIGGER trg_person_erasure_event_no_truncate BEFORE TRUNCATE ON users.person_erasure_events
    FOR EACH STATEMENT EXECUTE FUNCTION users.reject_external_identity_event_mutation();
