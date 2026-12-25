-- #62 / OH-030: validates the checks that V53 added NOT VALID. VALIDATE CONSTRAINT scans the table
-- while concurrent writes continue, and it runs in its own transaction. Every existing row already
-- satisfies the checks, so nothing is rewritten.
SET LOCAL lock_timeout = '5s';

ALTER TABLE access_control.administrative_grant_audit_events
    VALIDATE CONSTRAINT ck_authorization_administrative_grant_audit_permission;
ALTER TABLE access_control.administrative_grant_audit_events
    VALIDATE CONSTRAINT ck_authorization_administrative_grant_audit_permission_scope;
ALTER TABLE bootstrap.first_operator_ceremony_events
    VALIDATE CONSTRAINT ck_bootstrap_first_operator_ceremony_events_permissions;
