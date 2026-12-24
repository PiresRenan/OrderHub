-- #62 / OH-030: the permission to administer Platform grants, and the whole set the first-operator
-- ceremony now grants. The two closed lists of the grant evidence are widened by one code, and the
-- ceremony evidence gains the list of what was granted. The replacement checks are added NOT VALID,
-- which takes only a short lock and already applies to every new row; V54 validates them in a separate
-- transaction. The previous application version keeps working: it never names the new code and its
-- evidence statement leaves the new column NULL.
SET LOCAL lock_timeout = '5s';

INSERT INTO access_control.permissions (code, persona, administrative_scope)
VALUES ('PLATFORM_GRANTS_MANAGE', NULL, 'PLATFORM');

ALTER TABLE access_control.administrative_grant_audit_events
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_authorization_administrative_grant_audit_permission,
    ADD CONSTRAINT ck_authorization_administrative_grant_audit_permission
        CHECK (permission_code IN (
            'PLATFORM_ORGANIZATIONS_VIEW',
            'PLATFORM_ORGANIZATIONS_MANAGE',
            'PLATFORM_TENANTS_MANAGE',
            'PLATFORM_ORGANIZATION_GRANTS_MANAGE',
            'PLATFORM_GRANTS_MANAGE',
            'ORGANIZATION_TENANTS_VIEW'
        )) NOT VALID,
    -- squawk-ignore ban-drop-constraint -- the replacement check is added in the same statement, so the guarantee never lapses
    DROP CONSTRAINT ck_authorization_administrative_grant_audit_permission_scope,
    ADD CONSTRAINT ck_authorization_administrative_grant_audit_permission_scope
        CHECK (
            (scope_type = 'PLATFORM' AND permission_code IN (
                'PLATFORM_ORGANIZATIONS_VIEW',
                'PLATFORM_ORGANIZATIONS_MANAGE',
                'PLATFORM_TENANTS_MANAGE',
                'PLATFORM_ORGANIZATION_GRANTS_MANAGE',
                'PLATFORM_GRANTS_MANAGE'
            ))
            OR (scope_type = 'ORGANIZATION' AND permission_code = 'ORGANIZATION_TENANTS_VIEW')
        ) NOT VALID;

ALTER TABLE bootstrap.first_operator_ceremony_events
    ADD COLUMN granted_permissions text[];

ALTER TABLE bootstrap.first_operator_ceremony_events
    ADD CONSTRAINT ck_bootstrap_first_operator_ceremony_events_permissions
        CHECK (granted_permissions IS NULL OR granted_permissions = ARRAY[
            'PLATFORM_ORGANIZATIONS_VIEW',
            'PLATFORM_ORGANIZATIONS_MANAGE',
            'PLATFORM_TENANTS_MANAGE',
            'PLATFORM_ORGANIZATION_GRANTS_MANAGE',
            'PLATFORM_GRANTS_MANAGE'
        ]::text[]) NOT VALID;
