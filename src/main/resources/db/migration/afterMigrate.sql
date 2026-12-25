-- #68 / OH-034: applies the privileges of the application account after every
-- migration, in one block so they change at once and a previous version that
-- is still running never sees them half applied.
--
-- Without the orderhub_app account (a development database, most tests) the
-- block only warns. With it, everything is revoked and then exactly the matrix
-- below is granted. Triggers run with the privileges of the account that
-- writes, so the matrix also covers what the trigger functions read and write.
--
-- Matrix notes:
--   * row_lock: SELECT ... FOR UPDATE/SHARE needs UPDATE on at least one
--     column. For a table the application only locks, UPDATE is granted on
--     the last primary key column alone.
--   * MAINTAIN: LOCK TABLE ... IN SHARE (or stronger) mode needs a
--     whole-table privilege; it is granted on the two role tables only.
--   * Audit tables: INSERT and SELECT only.
--   * DELETE on the three one-time proof tables is for their purge; a trigger protects recent proofs (ADR-0033).
--   * A table that does not exist yet (an older target version) is skipped.
DO $orderhub$
DECLARE
    schemas CONSTANT text[] := ARRAY['access_control', 'analytics', 'bootstrap', 'catalog', 'customers',
        'inventory', 'orders', 'organizations', 'tenants', 'users', 'workforce', 'public'];
    entry record;
    target regclass;
    lock_column text;
    schema_name text;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'orderhub_app') THEN
        RAISE WARNING 'orderhub_app does not exist: application privileges were not applied';
        RETURN;
    END IF;

    FOREACH schema_name IN ARRAY schemas LOOP
        IF to_regnamespace(schema_name) IS NULL THEN
            CONTINUE;
        END IF;
        EXECUTE format('REVOKE ALL ON ALL TABLES IN SCHEMA %I FROM orderhub_app', schema_name);
        EXECUTE format('REVOKE ALL ON ALL SEQUENCES IN SCHEMA %I FROM orderhub_app', schema_name);
        EXECUTE format('REVOKE ALL ON ALL FUNCTIONS IN SCHEMA %I FROM orderhub_app', schema_name);
        EXECUTE format('REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA %I FROM PUBLIC', schema_name);
        -- The public schema is not owned by the migration account: its USAGE comes from PUBLIC.
        IF schema_name <> 'public' THEN
            EXECUTE format('REVOKE ALL ON SCHEMA %I FROM orderhub_app', schema_name);
            EXECUTE format('GRANT USAGE ON SCHEMA %I TO orderhub_app', schema_name);
        END IF;
    END LOOP;

    FOR entry IN
        SELECT * FROM (VALUES
            ('access_control', 'permissions', 'SELECT', false),
            ('access_control', 'role_code_registry', 'SELECT, INSERT', false),
            ('access_control', 'role_definitions', 'SELECT, INSERT, MAINTAIN', false),
            ('access_control', 'role_permissions', 'SELECT, INSERT, MAINTAIN', false),
            ('access_control', 'role_assignments', 'SELECT, INSERT', false),
            ('access_control', 'user_permission_overrides', 'SELECT', false),
            ('access_control', 'administrative_grants', 'SELECT, INSERT, DELETE', true),
            ('access_control', 'administrative_grant_audit_events', 'SELECT, INSERT', false),
            ('access_control', 'staff_provisioning_role_events', 'SELECT, INSERT', false),
            ('analytics', 'subject_pseudonyms', 'SELECT, INSERT, UPDATE', false),
            ('analytics', 'workforce_authority_change_facts', 'SELECT, INSERT, DELETE', true),
            ('bootstrap', 'first_operator_ceremony', 'SELECT, UPDATE', false),
            ('bootstrap', 'first_operator_ceremony_events', 'SELECT, INSERT', false),
            ('catalog', 'products', 'SELECT, INSERT, UPDATE', false),
            ('catalog', 'product_variants', 'SELECT, INSERT, UPDATE', false),
            ('catalog', 'product_categories', 'SELECT, INSERT, DELETE', false),
            ('catalog', 'product_variant_attributes', 'SELECT, INSERT, DELETE', false),
            ('catalog', 'categories', 'SELECT, INSERT, UPDATE', false),
            ('catalog', 'category_hierarchy_guards', 'SELECT, INSERT', true),
            ('catalog', 'variant_base_prices', 'SELECT, INSERT, UPDATE', false),
            ('catalog', 'media', '', false),
            ('catalog', 'administrative_audit_events', 'SELECT, INSERT', false),
            ('customers', 'customer_profiles', 'SELECT, INSERT', false),
            ('customers', 'customer_profile_events', 'SELECT, INSERT', false),
            ('customers', 'account_link_proofs', 'SELECT, INSERT, UPDATE, DELETE', false),
            ('customers', 'customer_account_bindings', 'SELECT, INSERT', false),
            ('customers', 'account_link_events', 'SELECT, INSERT', false),
            ('inventory', 'inventory_commitments', 'SELECT, INSERT', false),
            ('inventory', 'inventory_positions', 'SELECT, INSERT, UPDATE', false),
            ('inventory', 'tenant_policies', 'SELECT, INSERT, UPDATE', false),
            ('inventory', 'movements', 'SELECT, INSERT', false),
            ('inventory', 'policy_changes', 'SELECT, INSERT', false),
            ('orders', 'orders', 'SELECT, INSERT', false),
            ('orders', 'order_items', 'SELECT, INSERT', false),
            ('orders', 'order_request_idempotency', 'SELECT, INSERT, UPDATE', false),
            ('organizations', 'organizations', 'SELECT, INSERT, UPDATE', false),
            ('organizations', 'tenant_placements', 'SELECT, INSERT, UPDATE, DELETE', false),
            ('organizations', 'administrative_audit_events', 'SELECT, INSERT', false),
            ('tenants', 'tenants', 'SELECT, INSERT, UPDATE', false),
            ('tenants', 'administrative_audit_events', 'SELECT, INSERT', false),
            ('users', 'users', 'SELECT, INSERT', true),
            ('users', 'external_identity_bindings', 'SELECT, INSERT', false),
            ('users', 'external_identity_link_proofs', 'SELECT, INSERT, UPDATE, DELETE', false),
            ('users', 'external_identity_events', 'SELECT, INSERT', false),
            ('users', 'person_erasure_events', '', false),
            ('users', 'tenant_memberships', 'SELECT, INSERT, UPDATE', false),
            ('users', 'tenant_membership_events', 'SELECT, INSERT', false),
            ('workforce', 'departments', 'SELECT, INSERT', true),
            ('workforce', 'job_positions', 'SELECT, INSERT', true),
            ('workforce', 'job_position_permissions', 'SELECT, INSERT', true),
            ('workforce', 'reporting_relationships', 'SELECT', false),
            ('workforce', 'staff_profiles', 'SELECT, INSERT', true),
            ('workforce', 'staff_placements', 'SELECT, INSERT, UPDATE', false),
            ('workforce', 'staff_provisioning_intents', 'SELECT, INSERT, UPDATE, DELETE', false),
            ('workforce', 'provisioning_events', 'SELECT, INSERT', false),
            ('workforce', 'audit_events', 'SELECT, INSERT', false),
            ('public', 'event_publication', 'SELECT, INSERT, UPDATE, DELETE', false),
            ('public', 'flyway_schema_history', 'SELECT', false)
        ) AS matrix(schema_name, table_name, privileges, row_lock)
    LOOP
        target := to_regclass(format('%I.%I', entry.schema_name, entry.table_name));
        IF target IS NULL THEN
            CONTINUE;
        END IF;
        IF entry.privileges <> '' THEN
            EXECUTE format('GRANT %s ON TABLE %s TO orderhub_app', entry.privileges, target);
        END IF;
        IF entry.row_lock THEN
            SELECT a.attname INTO lock_column
            FROM pg_index i
            CROSS JOIN LATERAL unnest(i.indkey) WITH ORDINALITY AS key(attnum, position)
            JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = key.attnum
            WHERE i.indrelid = target AND i.indisprimary
            ORDER BY key.position DESC
            LIMIT 1;
            IF lock_column IS NULL THEN
                RAISE EXCEPTION 'row-lock table % has no primary key', target;
            END IF;
            EXECUTE format('GRANT UPDATE (%I) ON TABLE %s TO orderhub_app', lock_column, target);
        END IF;
    END LOOP;

    -- The one column of a Staff profile the application rewrites: it sets and erases the label.
    IF EXISTS (SELECT 1 FROM pg_attribute
               WHERE attrelid = to_regclass('workforce.staff_profiles') AND attname = 'staff_label' AND NOT attisdropped) THEN
        GRANT UPDATE (staff_label) ON TABLE workforce.staff_profiles TO orderhub_app;
    END IF;

    -- The one column of a binding the application rewrites. Replacing the pair is for erase-person, which runs with the
    -- owner account (ADR-0033).
    IF EXISTS (SELECT 1 FROM pg_attribute
               WHERE attrelid = to_regclass('users.external_identity_bindings') AND attname = 'active' AND NOT attisdropped) THEN
        GRANT UPDATE (active) ON TABLE users.external_identity_bindings TO orderhub_app;
    END IF;

    -- Functions the application calls, directly or from a trigger. Every other
    -- function loses EXECUTE for PUBLIC above; trigger functions need none.
    IF to_regprocedure('access_control.acquire_staff_provisioning_authority_lock(uuid, uuid)') IS NOT NULL THEN
        GRANT EXECUTE ON FUNCTION access_control.acquire_staff_provisioning_authority_lock(uuid, uuid) TO orderhub_app;
    END IF;
    IF to_regprocedure('workforce.acquire_governance_tenant_lock(uuid)') IS NOT NULL THEN
        GRANT EXECUTE ON FUNCTION workforce.acquire_governance_tenant_lock(uuid) TO orderhub_app;
    END IF;
    IF to_regprocedure('workforce.acquire_reporting_tenant_lock(uuid)') IS NOT NULL THEN
        GRANT EXECUTE ON FUNCTION workforce.acquire_reporting_tenant_lock(uuid) TO orderhub_app;
    END IF;
END
$orderhub$;
