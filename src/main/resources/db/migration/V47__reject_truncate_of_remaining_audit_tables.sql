-- #68 / OH-034: four append-only evidence tables still accepted TRUNCATE, which
-- bypasses their row triggers. Each now gets the same BEFORE TRUNCATE statement
-- trigger, with the function the table already uses, so the guard also holds
-- against the schema owner. Adding a trigger takes a short lock on each table.
SET LOCAL lock_timeout = '5s';

CREATE TRIGGER trg_authorization_administrative_grant_audit_no_truncate
    BEFORE TRUNCATE ON access_control.administrative_grant_audit_events
    FOR EACH STATEMENT
    EXECUTE FUNCTION access_control.reject_administrative_grant_audit_mutation();

CREATE TRIGGER trg_organization_administrative_audit_no_truncate
    BEFORE TRUNCATE ON organizations.administrative_audit_events
    FOR EACH STATEMENT
    EXECUTE FUNCTION organizations.reject_administrative_audit_mutation();

CREATE TRIGGER trg_tenant_administrative_audit_no_truncate
    BEFORE TRUNCATE ON tenants.administrative_audit_events
    FOR EACH STATEMENT
    EXECUTE FUNCTION tenants.reject_administrative_audit_mutation();

CREATE TRIGGER trg_workforce_audit_no_truncate
    BEFORE TRUNCATE ON workforce.audit_events
    FOR EACH STATEMENT
    EXECUTE FUNCTION workforce.reject_audit_event_mutation();
