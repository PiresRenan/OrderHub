package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import io.github.piresrenan.orderhub.support.DatabaseAccounts;

/**
 * Why: the application account must hold exactly the privileges the code needs and nothing that changes the
 * schema or rewrites evidence (#68, OH-034).
 * Scenario: a real PostgreSQL with the real {@code roles.sql} and the real Flyway migrations run as the owner.
 * Covers: refusals of the application account, the trigger that also stops the owner, the catalog compared with
 * a matrix written here, an unlisted table, and re-applying the permissions.
 * Prevents: a missing or excessive privilege, a table added without a matrix row, and a TRUNCATE of evidence.
 */
@Testcontainers
class DatabaseAccountsTest {
    private static final String PERMISSION_DENIED = "42501";
    private static final String CHECK_VIOLATION = "23514";
    private static final String[] LOCATIONS = {"classpath:db/migration", "classpath:db/baseline"};

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    /** Tables that refuse UPDATE and DELETE by trigger. */
    private static final List<String> APPEND_ONLY = List.of(
            "access_control.administrative_grant_audit_events", "access_control.staff_provisioning_role_events",
            "bootstrap.first_operator_ceremony_events", "catalog.administrative_audit_events",
            "customers.account_link_events", "customers.customer_profile_events", "inventory.movements", "inventory.policy_changes",
            "organizations.administrative_audit_events", "tenants.administrative_audit_events",
            "users.external_identity_events", "users.person_erasure_events", "users.tenant_membership_events",
            "workforce.audit_events",
            "workforce.provisioning_events");

    /** The 15 tables above plus the single-row ceremony, which also refuses TRUNCATE. */
    private static final List<String> TRUNCATE_GUARDED = withCeremony();

    /** Expected privileges of the application account, written independently of afterMigrate.sql. */
    private static final Map<String, String> MATRIX = matrix();

    /** Tables the application only locks: UPDATE on exactly one primary key column. */
    private static final Set<String> ROW_LOCK_ONLY = Set.of("access_control.administrative_grants",
            "analytics.workforce_authority_change_facts", "catalog.category_hierarchy_guards", "users.users",
            "workforce.departments", "workforce.job_positions", "workforce.job_position_permissions",
            "workforce.staff_profiles",
            // Not a lock: the one column of a binding the application rewrites.
            "users.external_identity_bindings");

    private static int databases;

    @Test
    void applicationAccountCannotTruncateUpdateOrDeleteEvidenceNorChangeTheSchema() throws Exception {
        var database = migrated();
        try (var app = DatabaseAccounts.connect(POSTGRES, database, DatabaseAccounts.APP);
                var owner = DatabaseAccounts.connect(POSTGRES, database, DatabaseAccounts.OWNER)) {
            for (var table : TRUNCATE_GUARDED) {
                assertThat(sqlState(app, "TRUNCATE " + table)).as("app TRUNCATE %s", table).isEqualTo(PERMISSION_DENIED);
            }
            for (var table : APPEND_ONLY) {
                var column = firstColumn(owner, table);
                assertThat(sqlState(app, "UPDATE " + table + " SET " + column + " = " + column))
                        .as("app UPDATE %s", table).isEqualTo(PERMISSION_DENIED);
                assertThat(sqlState(app, "DELETE FROM " + table)).as("app DELETE %s", table).isEqualTo(PERMISSION_DENIED);
            }
            assertThat(sqlState(app, "ALTER TABLE users.users ADD COLUMN probe integer")).isEqualTo(PERMISSION_DENIED);
            assertThat(sqlState(app, "CREATE TABLE public.probe (id integer)")).isEqualTo(PERMISSION_DENIED);
            assertThat(sqlState(app, "CREATE TABLE users.probe (id integer)")).isEqualTo(PERMISSION_DENIED);
            assertThat(sqlState(app, "CREATE SCHEMA probe")).isEqualTo(PERMISSION_DENIED);
            assertThat(sqlState(app, "CREATE TEMP TABLE probe (id integer)")).isEqualTo(PERMISSION_DENIED);
            assertThat(sqlState(app, "SET ROLE " + DatabaseAccounts.OWNER)).isEqualTo(PERMISSION_DENIED);
        }
    }

    @Test
    void everyEvidenceTableRefusesTruncateEvenForTheOwner() throws Exception {
        var database = migrated();
        try (var owner = DatabaseAccounts.connect(POSTGRES, database, DatabaseAccounts.OWNER)) {
            assertThat(TRUNCATE_GUARDED).hasSize(16);
            for (var table : TRUNCATE_GUARDED) {
                assertThat(sqlState(owner, "TRUNCATE " + table + " CASCADE")).as("owner TRUNCATE %s", table).isEqualTo(CHECK_VIOLATION);
            }
        }
    }

    @Test
    void neitherAccountCanSwitchOffTheTriggersWithTheReplicationRole() throws Exception {
        var database = migrated();
        for (var account : new String[] {DatabaseAccounts.OWNER, DatabaseAccounts.APP}) {
            try (var connection = DatabaseAccounts.connect(POSTGRES, database, account)) {
                assertThat(sqlState(connection, "SET session_replication_role = replica"))
                        .as("%s SET", account).isEqualTo(PERMISSION_DENIED);
                assertThat(sqlState(connection, "SET LOCAL session_replication_role = replica"))
                        .as("%s SET LOCAL", account).isEqualTo(PERMISSION_DENIED);
            }
        }
    }

    @Test
    void lockingPrivilegesComeOnlyWhereTheCodeNeedsThem() throws Exception {
        var database = migrated();
        try (var app = DatabaseAccounts.connect(POSTGRES, database, DatabaseAccounts.APP)) {
            app.setAutoCommit(false);
            assertThat(sqlState(app, "SELECT id FROM users.users FOR UPDATE")).isNull();
            assertThat(sqlState(app, "SELECT id FROM users.users FOR SHARE")).isNull();
            assertThat(sqlState(app, "LOCK TABLE access_control.role_definitions, access_control.role_permissions IN SHARE MODE"))
                    .isNull();
            assertThat(sqlState(app, "LOCK TABLE access_control.role_definitions, access_control.role_permissions "
                    + "IN SHARE ROW EXCLUSIVE MODE")).isNull();
            app.rollback();
            assertThat(sqlState(app, "LOCK TABLE users.users IN SHARE MODE")).isEqualTo(PERMISSION_DENIED);
            app.rollback();
            assertThat(sqlState(app, "UPDATE workforce.departments SET tenant_id = tenant_id")).isEqualTo(PERMISSION_DENIED);
            app.rollback();
            assertThat(sqlState(app, "SELECT access_control.acquire_staff_provisioning_authority_lock("
                    + "gen_random_uuid(), gen_random_uuid())")).isNull();
            assertThat(sqlState(app, "SELECT workforce.acquire_reporting_tenant_lock(gen_random_uuid())")).isNull();
            assertThat(sqlState(app, "SELECT workforce.reject_audit_event_mutation()")).isEqualTo(PERMISSION_DENIED);
            app.rollback();
        }
    }

    @Test
    void catalogPermissionsEqualTheMatrixWrittenHereAndAnUnlistedTableFails() throws Exception {
        var database = migrated();
        var owner = new JdbcTemplate(source(database, DatabaseAccounts.OWNER));

        assertThat(grantedTo(owner)).isEqualTo(MATRIX);
        assertThat(rowLockColumns(owner)).containsOnlyKeys(ROW_LOCK_ONLY.toArray(String[]::new));
        // One key column per table; the Staff profile also has the label the application sets and erases.
        rowLockColumns(owner).forEach((table, columns) -> assertThat(columns).as(table)
                .hasSize(table.equals("workforce.staff_profiles") ? 2 : 1));
        assertThat(publicHoldsAnything(owner)).isEmpty();
        assertThat(executableFunctions(owner)).containsExactlyInAnyOrder(
                "access_control.acquire_staff_provisioning_authority_lock(requested_user_id uuid, requested_tenant_id uuid)",
                "workforce.acquire_governance_tenant_lock(requested_tenant_id uuid)",
                "workforce.acquire_reporting_tenant_lock(requested_tenant_id uuid)");
        assertThat(unlistedTables(owner)).isEmpty();

        owner.execute("CREATE TABLE tenants.unlisted_probe (id uuid PRIMARY KEY)");
        migrate(database);

        assertThat(unlistedTables(owner)).containsExactly("tenants.unlisted_probe");
        assertThat(grantedTo(owner)).isEqualTo(MATRIX);
    }

    @Test
    void migratingAgainRestoresTheSamePermissions() throws Exception {
        var database = migrated();
        var owner = new JdbcTemplate(source(database, DatabaseAccounts.OWNER));
        var before = grantedTo(owner);
        owner.execute("REVOKE SELECT ON tenants.tenants FROM " + DatabaseAccounts.APP);
        owner.execute("GRANT TRUNCATE ON users.users TO " + DatabaseAccounts.APP);
        assertThat(grantedTo(owner)).isNotEqualTo(before);

        migrate(database);

        assertThat(grantedTo(owner)).isEqualTo(before);
        migrate(database);
        assertThat(grantedTo(owner)).isEqualTo(before);
    }

    private static String migrated() {
        var name = "accounts_" + (++databases);
        new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()))
                .execute("CREATE DATABASE " + name);
        DatabaseAccounts.install(POSTGRES, name);
        migrate(name);
        return name;
    }

    private static void migrate(String database) {
        Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false")).dataSource(source(database, DatabaseAccounts.OWNER)).locations(LOCATIONS).load().migrate();
    }

    private static DataSource source(String database, String account) {
        return new DriverManagerDataSource(DatabaseAccounts.url(POSTGRES, database), account,
                DatabaseAccounts.OWNER.equals(account) ? DatabaseAccounts.OWNER_PASSWORD : DatabaseAccounts.APP_PASSWORD);
    }

    /** SQLSTATE of the failure, or null when the statement succeeds. */
    private static String sqlState(Connection connection, String sql) {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
            return null;
        } catch (SQLException exception) {
            return exception.getSQLState();
        } finally {
            try {
                if (!connection.getAutoCommit()) {
                    connection.rollback();
                }
            } catch (SQLException ignored) {
                // The assertion on the returned state is the evidence; a failed rollback surfaces on the next call.
            }
        }
    }

    private static String firstColumn(Connection connection, String table) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT attname FROM pg_attribute WHERE attrelid = ?::regclass AND attnum > 0 AND NOT attisdropped "
                        + "ORDER BY attnum LIMIT 1")) {
            statement.setString(1, table);
            try (var rows = statement.executeQuery()) {
                rows.next();
                return rows.getString(1);
            }
        }
    }

    private static final String APP_TABLES = """
            SELECT n.nspname || '.' || c.relname AS name, c.oid
            FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE c.relkind IN ('r', 'p') AND n.nspname IN ('access_control', 'analytics', 'bootstrap', 'catalog',
                'customers', 'inventory', 'orders', 'organizations', 'tenants', 'users', 'workforce', 'public')
            """;

    /** Table-level privileges of the application account, from the catalog; tables without any are omitted. */
    private static Map<String, String> grantedTo(JdbcTemplate jdbc) {
        var granted = new TreeMap<String, String>();
        jdbc.query("""
                SELECT t.name, string_agg(x.privilege_type, ',' ORDER BY x.privilege_type) AS privileges
                FROM (""" + APP_TABLES + """
                ) t
                JOIN pg_class c ON c.oid = t.oid
                CROSS JOIN LATERAL aclexplode(c.relacl) x
                JOIN pg_roles r ON r.oid = x.grantee AND r.rolname = 'orderhub_app'
                GROUP BY t.name
                """, rows -> {
                    granted.put(rows.getString("name"), rows.getString("privileges"));
                });
        return granted;
    }

    /** Table to the columns on which the application account holds a column-level UPDATE. */
    private static Map<String, List<String>> rowLockColumns(JdbcTemplate jdbc) {
        var columns = new TreeMap<String, List<String>>();
        jdbc.query("""
                SELECT t.name, a.attname
                FROM (""" + APP_TABLES + """
                ) t
                JOIN pg_attribute a ON a.attrelid = t.oid
                CROSS JOIN LATERAL aclexplode(a.attacl) x
                JOIN pg_roles r ON r.oid = x.grantee AND r.rolname = 'orderhub_app'
                WHERE x.privilege_type = 'UPDATE'
                """, rows -> {
                    columns.computeIfAbsent(rows.getString("name"), key -> new ArrayList<>()).add(rows.getString("attname"));
                });
        // Each one must be a primary key column, except the Staff label (ADR-0027) and the activity of a binding.
        columns.forEach((table, names) -> assertThat(jdbc.queryForList("""
                SELECT a.attname FROM pg_index i JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = ANY (i.indkey)
                WHERE i.indrelid = ?::regclass AND i.indisprimary
                """, String.class, table)).as("primary key of %s", table).containsAll(names.stream()
                        .filter(name -> !(table.equals("workforce.staff_profiles") && name.equals("staff_label")))
                        .filter(name -> !(table.equals("users.external_identity_bindings") && name.equals("active")))
                        .toList()));
        return columns;
    }

    /** Anything PUBLIC holds on a table, column or function of the application schemas. */
    private static List<String> publicHoldsAnything(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                SELECT t.name FROM (""" + APP_TABLES + """
                ) t JOIN pg_class c ON c.oid = t.oid CROSS JOIN LATERAL aclexplode(c.relacl) x WHERE x.grantee = 0
                UNION ALL
                SELECT p.oid::regprocedure::text FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                CROSS JOIN LATERAL aclexplode(p.proacl) x
                WHERE x.grantee = 0 AND n.nspname IN ('access_control', 'analytics', 'bootstrap', 'catalog', 'customers',
                'inventory', 'orders', 'organizations', 'tenants', 'users', 'workforce')
                """, String.class);
    }

    /** Functions of the application schemas the application account may execute. */
    private static List<String> executableFunctions(JdbcTemplate jdbc) {
        return jdbc.queryForList("""
                SELECT n.nspname || '.' || p.proname || '(' || pg_get_function_arguments(p.oid) || ')'
                FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace
                CROSS JOIN LATERAL aclexplode(p.proacl) x JOIN pg_roles r ON r.oid = x.grantee AND r.rolname = 'orderhub_app'
                WHERE n.nspname IN ('access_control', 'analytics', 'bootstrap', 'catalog', 'customers', 'inventory',
                'orders', 'organizations', 'tenants', 'users', 'workforce')
                """, String.class);
    }

    /** Tables of the application schemas with no row in the matrix. */
    private static Set<String> unlistedTables(JdbcTemplate jdbc) {
        var unlisted = new TreeSet<>(jdbc.queryForList("SELECT name FROM (" + APP_TABLES + ") t", String.class));
        unlisted.removeAll(MATRIX.keySet());
        unlisted.removeAll(NO_PRIVILEGE_TABLES);
        return unlisted;
    }

    /** Listed in the matrix with no privilege at all. */
    private static final Set<String> NO_PRIVILEGE_TABLES = Set.of("catalog.media", "users.person_erasure_events");

    private static List<String> withCeremony() {
        var tables = new ArrayList<>(APPEND_ONLY);
        tables.add("bootstrap.first_operator_ceremony");
        return List.copyOf(tables);
    }

    private static Map<String, String> matrix() {
        var rows = new TreeMap<String, String>();
        rows.put("access_control.permissions", "SELECT");
        rows.put("access_control.role_code_registry", "INSERT,SELECT");
        rows.put("access_control.role_definitions", "INSERT,MAINTAIN,SELECT");
        rows.put("access_control.role_permissions", "INSERT,MAINTAIN,SELECT");
        rows.put("access_control.role_assignments", "INSERT,SELECT");
        rows.put("access_control.user_permission_overrides", "SELECT");
        rows.put("access_control.administrative_grants", "DELETE,INSERT,SELECT");
        rows.put("access_control.administrative_grant_audit_events", "INSERT,SELECT");
        rows.put("access_control.staff_provisioning_role_events", "INSERT,SELECT");
        rows.put("analytics.subject_pseudonyms", "INSERT,SELECT,UPDATE");
        rows.put("analytics.workforce_authority_change_facts", "DELETE,INSERT,SELECT");
        rows.put("bootstrap.first_operator_ceremony", "SELECT,UPDATE");
        rows.put("bootstrap.first_operator_ceremony_events", "INSERT,SELECT");
        rows.put("catalog.products", "INSERT,SELECT,UPDATE");
        rows.put("catalog.product_variants", "INSERT,SELECT,UPDATE");
        rows.put("catalog.product_categories", "DELETE,INSERT,SELECT");
        rows.put("catalog.product_variant_attributes", "DELETE,INSERT,SELECT");
        rows.put("catalog.categories", "INSERT,SELECT,UPDATE");
        rows.put("catalog.category_hierarchy_guards", "INSERT,SELECT");
        rows.put("catalog.variant_base_prices", "INSERT,SELECT,UPDATE");
        rows.put("catalog.administrative_audit_events", "INSERT,SELECT");
        rows.put("customers.customer_profiles", "INSERT,SELECT");
        rows.put("customers.customer_profile_events", "INSERT,SELECT");
        rows.put("customers.account_link_proofs", "DELETE,INSERT,SELECT,UPDATE");
        rows.put("customers.customer_account_bindings", "INSERT,SELECT");
        rows.put("customers.account_link_events", "INSERT,SELECT");
        rows.put("inventory.inventory_commitments", "INSERT,SELECT");
        rows.put("inventory.inventory_positions", "INSERT,SELECT,UPDATE");
        rows.put("inventory.tenant_policies", "INSERT,SELECT,UPDATE");
        rows.put("inventory.movements", "INSERT,SELECT");
        rows.put("inventory.policy_changes", "INSERT,SELECT");
        rows.put("orders.orders", "INSERT,SELECT");
        rows.put("orders.order_items", "INSERT,SELECT");
        rows.put("orders.order_request_idempotency", "INSERT,SELECT,UPDATE");
        rows.put("organizations.organizations", "INSERT,SELECT,UPDATE");
        rows.put("organizations.tenant_placements", "DELETE,INSERT,SELECT,UPDATE");
        rows.put("organizations.administrative_audit_events", "INSERT,SELECT");
        rows.put("tenants.tenants", "INSERT,SELECT,UPDATE");
        rows.put("tenants.administrative_audit_events", "INSERT,SELECT");
        rows.put("users.users", "INSERT,SELECT");
        rows.put("users.external_identity_bindings", "INSERT,SELECT");
        rows.put("users.external_identity_link_proofs", "DELETE,INSERT,SELECT,UPDATE");
        rows.put("users.external_identity_events", "INSERT,SELECT");
        rows.put("users.tenant_memberships", "INSERT,SELECT,UPDATE");
        rows.put("users.tenant_membership_events", "INSERT,SELECT");
        rows.put("workforce.departments", "INSERT,SELECT");
        rows.put("workforce.job_positions", "INSERT,SELECT");
        rows.put("workforce.job_position_permissions", "INSERT,SELECT");
        rows.put("workforce.reporting_relationships", "SELECT");
        rows.put("workforce.staff_profiles", "INSERT,SELECT");
        rows.put("workforce.staff_placements", "INSERT,SELECT,UPDATE");
        rows.put("workforce.staff_provisioning_intents", "DELETE,INSERT,SELECT,UPDATE");
        rows.put("workforce.provisioning_events", "INSERT,SELECT");
        rows.put("workforce.audit_events", "INSERT,SELECT");
        rows.put("public.event_publication", "DELETE,INSERT,SELECT,UPDATE");
        rows.put("public.flyway_schema_history", "SELECT");
        return Map.copyOf(rows);
    }
}
