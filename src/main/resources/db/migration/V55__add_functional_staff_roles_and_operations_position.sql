-- #62 / OH-031 (ADR-0026): the five functional Staff roles, and in every Tenant that has the governor position
-- the department and position OPERATIONS_V1, whose ceiling is the union of those roles. Data only.
-- A Tenant that already uses one of the role codes refuses the whole migration through the role code registry
-- (pk_authorization_role_code_registry): the code would name two different authorities.
SET LOCAL lock_timeout = '5s';

INSERT INTO access_control.role_definitions (role_id, tenant_id, code, persona, authority_band, mutability)
VALUES
    ('00000000-0000-4000-8000-000000000101', NULL, 'CATALOG_MANAGER', 'STAFF', 'OPERATIONAL', 'BUILTIN_FUNCTIONAL'),
    ('00000000-0000-4000-8000-000000000102', NULL, 'INVENTORY_OPERATOR', 'STAFF', 'OPERATIONAL', 'BUILTIN_FUNCTIONAL'),
    ('00000000-0000-4000-8000-000000000103', NULL, 'INVENTORY_MANAGER', 'STAFF', 'OPERATIONAL', 'BUILTIN_FUNCTIONAL'),
    ('00000000-0000-4000-8000-000000000104', NULL, 'OPERATIONS_MANAGER', 'STAFF', 'OPERATIONAL', 'BUILTIN_FUNCTIONAL'),
    ('00000000-0000-4000-8000-000000000105', NULL, 'AUDITOR', 'STAFF', 'OPERATIONAL', 'BUILTIN_FUNCTIONAL');

INSERT INTO access_control.role_permissions (role_id, permission_code)
SELECT d.role_id, p.permission_code
FROM (VALUES
    ('CATALOG_MANAGER', 'CATALOG_VIEW'),
    ('CATALOG_MANAGER', 'CATALOG_MANAGE'),
    ('CATALOG_MANAGER', 'CATALOG_PRICE_MANAGE'),
    ('CATALOG_MANAGER', 'INVENTORY_VIEW'),
    ('INVENTORY_OPERATOR', 'CATALOG_VIEW'),
    ('INVENTORY_OPERATOR', 'INVENTORY_VIEW'),
    ('INVENTORY_OPERATOR', 'INVENTORY_RECEIVE'),
    ('INVENTORY_MANAGER', 'CATALOG_VIEW'),
    ('INVENTORY_MANAGER', 'INVENTORY_VIEW'),
    ('INVENTORY_MANAGER', 'INVENTORY_RECEIVE'),
    ('INVENTORY_MANAGER', 'INVENTORY_ADJUST'),
    ('INVENTORY_MANAGER', 'INVENTORY_POLICY_MANAGE'),
    ('OPERATIONS_MANAGER', 'CATALOG_VIEW'),
    ('OPERATIONS_MANAGER', 'CATALOG_MANAGE'),
    ('OPERATIONS_MANAGER', 'CATALOG_PRICE_MANAGE'),
    ('OPERATIONS_MANAGER', 'INVENTORY_VIEW'),
    ('OPERATIONS_MANAGER', 'INVENTORY_RECEIVE'),
    ('OPERATIONS_MANAGER', 'INVENTORY_ADJUST'),
    ('OPERATIONS_MANAGER', 'INVENTORY_POLICY_MANAGE'),
    ('AUDITOR', 'CATALOG_VIEW'),
    ('AUDITOR', 'INVENTORY_VIEW'),
    ('AUDITOR', 'TENANT_MEMBERS_VIEW')
) AS p(role_code, permission_code)
JOIN access_control.role_definitions d ON d.code = p.role_code AND d.tenant_id IS NULL;

INSERT INTO workforce.departments (department_id, tenant_id, code, name)
SELECT gen_random_uuid(), g.tenant_id, 'OPERATIONS_V1', 'Operations'
FROM workforce.job_positions g
WHERE g.code = 'INITIAL_GOVERNANCE_V1';

INSERT INTO workforce.job_positions (position_id, tenant_id, code, title, authority_band)
SELECT gen_random_uuid(), g.tenant_id, 'OPERATIONS_V1', 'Operations staff', 'OPERATIONAL'
FROM workforce.job_positions g
WHERE g.code = 'INITIAL_GOVERNANCE_V1';

INSERT INTO workforce.job_position_permissions (tenant_id, position_id, permission_code)
SELECT j.tenant_id, j.position_id, ceiling.permission_code
FROM workforce.job_positions j
CROSS JOIN (
    SELECT DISTINCT p.permission_code
    FROM access_control.role_permissions p
    JOIN access_control.role_definitions d ON d.role_id = p.role_id
    WHERE d.tenant_id IS NULL
      AND d.code IN ('CATALOG_MANAGER', 'INVENTORY_OPERATOR', 'INVENTORY_MANAGER', 'OPERATIONS_MANAGER', 'AUDITOR')
) AS ceiling
WHERE j.code = 'OPERATIONS_V1';
