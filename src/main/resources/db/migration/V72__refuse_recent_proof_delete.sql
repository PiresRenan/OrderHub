-- OH-047 / ADR-0033: no account deletes a proof that has not been expired for 24 hours, so a proof that is being
-- consumed cannot disappear.
SET LOCAL lock_timeout = '5s';

CREATE FUNCTION users.refuse_recent_proof_delete()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.expires_at > clock_timestamp() - INTERVAL '24 hours' THEN
        RAISE check_violation USING MESSAGE = 'A proof is deleted only 24 hours after it expired',
            CONSTRAINT = 'ck_external_identity_link_proofs_recent_delete';
    END IF;
    RETURN OLD;
END;
$$;
CREATE TRIGGER trg_external_identity_link_proofs_recent_delete BEFORE DELETE ON users.external_identity_link_proofs
    FOR EACH ROW EXECUTE FUNCTION users.refuse_recent_proof_delete();

CREATE FUNCTION customers.refuse_recent_proof_delete()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.expires_at > clock_timestamp() - INTERVAL '24 hours' THEN
        RAISE check_violation USING MESSAGE = 'A proof is deleted only 24 hours after it expired',
            CONSTRAINT = 'ck_account_link_proofs_recent_delete';
    END IF;
    RETURN OLD;
END;
$$;
CREATE TRIGGER trg_account_link_proofs_recent_delete BEFORE DELETE ON customers.account_link_proofs
    FOR EACH ROW EXECUTE FUNCTION customers.refuse_recent_proof_delete();

CREATE FUNCTION workforce.refuse_recent_proof_delete()
RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.expires_at > clock_timestamp() - INTERVAL '24 hours' THEN
        RAISE check_violation USING MESSAGE = 'A proof is deleted only 24 hours after it expired',
            CONSTRAINT = 'ck_staff_provisioning_intents_recent_delete';
    END IF;
    RETURN OLD;
END;
$$;
CREATE TRIGGER trg_staff_provisioning_intents_recent_delete BEFORE DELETE ON workforce.staff_provisioning_intents
    FOR EACH ROW EXECUTE FUNCTION workforce.refuse_recent_proof_delete();
