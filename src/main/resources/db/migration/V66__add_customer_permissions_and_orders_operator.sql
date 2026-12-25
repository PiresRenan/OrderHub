-- OH-046 / ADR-0032 and ADR-0026: the Customer permissions, the ORDERS_OPERATOR role and what each existing
-- authority receives. Data only. A Tenant that already uses the new role code refuses the whole migration through
-- the role code registry.
SET LOCAL lock_timeout = '5s';

INSERT INTO access_control.permissions (code, persona)
VALUES
    ('CUSTOMERS_VIEW', 'STAFF'),
    ('CUSTOMERS_MANAGE', 'STAFF'),
    ('CUSTOMER_CATALOG_VIEW', 'CUSTOMER');

INSERT INTO access_control.role_definitions (role_id, tenant_id, code, persona, authority_band, mutability)
VALUES ('00000000-0000-4000-8000-000000000106', NULL, 'ORDERS_OPERATOR', 'STAFF', 'OPERATIONAL',
        'BUILTIN_FUNCTIONAL');

INSERT INTO access_control.role_permissions (role_id, permission_code)
SELECT d.role_id, p.permission_code
FROM (VALUES
    ('ORDERS_OPERATOR', 'CATALOG_VIEW'),
    ('ORDERS_OPERATOR', 'INVENTORY_VIEW'),
    ('ORDERS_OPERATOR', 'CUSTOMERS_VIEW'),
    ('ORDERS_OPERATOR', 'CUSTOMERS_MANAGE'),
    ('ORDERS_OPERATOR', 'ORDERS_VIEW'),
    ('OPERATIONS_MANAGER', 'CUSTOMERS_VIEW'),
    ('OPERATIONS_MANAGER', 'CUSTOMERS_MANAGE'),
    ('OPERATIONS_MANAGER', 'ORDERS_VIEW'),
    ('INVENTORY_MANAGER', 'ORDERS_VIEW'),
    ('AUDITOR', 'CUSTOMERS_VIEW'),
    ('AUDITOR', 'ORDERS_VIEW')
) AS p(role_code, permission_code)
JOIN access_control.role_definitions d ON d.code = p.role_code AND d.tenant_id IS NULL;

-- The governor role of each Tenant and the governor position.
INSERT INTO access_control.role_permissions (role_id, permission_code)
SELECT d.role_id, p.permission_code
FROM access_control.role_definitions d
CROSS JOIN (VALUES ('CUSTOMERS_VIEW'), ('CUSTOMERS_MANAGE')) AS p(permission_code)
WHERE d.code = 'INITIAL_TENANT_GOVERNANCE_V1' AND d.tenant_id IS NOT NULL;

INSERT INTO workforce.job_position_permissions (tenant_id, position_id, permission_code)
SELECT j.tenant_id, j.position_id, p.permission_code
FROM workforce.job_positions j
CROSS JOIN (VALUES ('CUSTOMERS_VIEW'), ('CUSTOMERS_MANAGE')) AS p(permission_code)
WHERE j.code = 'INITIAL_GOVERNANCE_V1';

-- The ceiling of the operations position stays the union of the functional roles.
INSERT INTO workforce.job_position_permissions (tenant_id, position_id, permission_code)
SELECT j.tenant_id, j.position_id, p.permission_code
FROM workforce.job_positions j
CROSS JOIN (VALUES ('CUSTOMERS_VIEW'), ('CUSTOMERS_MANAGE'), ('ORDERS_VIEW')) AS p(permission_code)
WHERE j.code = 'OPERATIONS_V1';
