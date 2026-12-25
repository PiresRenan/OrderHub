package io.github.piresrenan.orderhub.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import io.github.piresrenan.orderhub.architecture.SqlGuards.Unscoped;
import io.github.piresrenan.orderhub.architecture.SqlTextReader.SqlText;

/**
 * Why: Tenant isolation has no row-level security in 1.0.0, so the SQL text itself is the guard.
 * Covers: who writes tenant memberships and whether every statement on a tenant table names the Tenant.
 * Prevents: a new writer of memberships, and a new or edited statement that reads or writes across Tenants.
 */
@Testcontainers
class SqlGuardsTest {

    private static final Path MAIN_SOURCES = Path.of("src", "main", "java");
    private static final Set<String> MEMBERSHIP_WRITERS =
            Set.of("PostgreSqlTenantMembershipRepository", "PostgreSqlTenantMembershipTransitionRepository");

    private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse(
            "postgres:18.6-trixie@sha256:4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
            .asCompatibleSubstituteFor("postgres");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName("orderhub_test").withUsername("orderhub_test").withPassword("synthetic-test-password");

    /** One table that a statement is allowed to leave without a Tenant, with the reason; its other tables stay guarded. */
    private record Exemption(String className, String table, String fragment, String reason) {
    }

    private static final List<Exemption> EXEMPTIONS = List.of(
            new Exemption("PostgreSqlWorkforceAuthorityChangeFactRetentionRepository", "analytics.workforce_authority_change_facts", "with candidates as",
                    "Retention removes expired facts of every Tenant by age and fact type; it is a platform routine."),
            new Exemption("PostgreSqlColdStartStaffAuthorizationRepository", "access_control.role_definitions", "lock table access_control.role_definitions",
                    "A table lock serializes the platform-level bootstrap; it reads or writes no row of a Tenant."),
            new Exemption("PostgreSqlStaffProvisioningAuthorizationRepository", "access_control.role_definitions", "lock table access_control.role_definitions",
                    "A table lock serializes staff provisioning against role changes; it reads or writes no row of a Tenant."),
            new Exemption("PostgreSqlRoleAssignmentRepository", "access_control.role_definitions", "join access_control.role_definitions role on role.role_id",
                    "The role id is globally unique and system roles belong to no Tenant, so the join is by id only."),
            new Exemption("PostgreSqlOrganizationTenantPlacementRepository", "organizations.tenant_placements", "where organization_id = ?",
                    "Lists the Tenants of one Organization after the Organization-level authorization."),
            new Exemption("PostgreSqlTenantMembershipScanRepository", "users.tenant_memberships", "where user_id = ? and status = ? order by",
                    "Discovery lists the Tenants of the authenticated user itself, before any Tenant is selected."),
            new Exemption("PostgreSqlTenantMembershipScanRepository", "users.tenant_memberships", "and tenant_id > ?",
                    "Same discovery, paginated: tenant_id > ? is a cursor over the user's Tenants, not an isolation predicate."),
            new Exemption("PostgreSqlStaffProvisioningIntentRepository", "workforce.staff_provisioning_intents", "where secret_digest = ?",
                    "A credential is redeemed by the digest of its secret; the Tenant is learned from the intent itself."),
            new Exemption("PostgreSqlStaffProvisioningIntentRepository", "workforce.staff_provisioning_intents", "set staff_label = null where intent_id in",
                    "Retention erases the label of long-expired invitations of every Tenant; it is a platform routine."),
            new Exemption("PostgreSqlExpiredCustomerLinkProofRepository", "customers.account_link_proofs", "delete from customers.account_link_proofs where proof_id = any",
                    "Retention removes long-expired proofs of every Tenant; it is a platform routine."),
            new Exemption("PostgreSqlExpiredStaffProofRepository", "workforce.staff_provisioning_intents", "delete from workforce.staff_provisioning_intents where intent_id = any",
                    "Retention removes long-expired proofs of every Tenant; it is a platform routine."),
            new Exemption("PostgreSqlUserIdentityErasureRepository", "users.tenant_memberships", "lock table users.tenant_memberships",
                    "A table lock keeps memberships still during one erasure; it reads or writes no row."),
            new Exemption("PostgreSqlUserIdentityErasureRepository", "users.tenant_memberships", "where user_id = ? and status <>",
                    "Erasing a person covers every Tenant of that person."),
            new Exemption("PostgreSqlStaffPersonErasureRepository", "workforce.staff_profiles", "select staff_id from workforce.staff_profiles",
                    "Erasing a person covers every Tenant of that person."),
            new Exemption("PostgreSqlStaffPersonErasureRepository", "workforce.staff_profiles", "set staff_label = null where user_id",
                    "Erasing a person covers every Tenant of that person."),
            new Exemption("PostgreSqlStaffPersonErasureRepository", "workforce.staff_provisioning_intents", "set staff_label = null where staff_label",
                    "Erasing a person covers every Tenant of that person."),
            new Exemption("PostgreSqlStaffPersonErasureRepository", "workforce.provisioning_events", "set staff_label = null where staff_label",
                    "Erasing a person covers every Tenant of that person."),
            new Exemption("PostgreSqlPseudonymErasureRepository", "analytics.subject_pseudonyms", "delete from analytics.subject_pseudonyms",
                    "Erasing a person covers every Tenant of that person."),
            new Exemption("PostgreSqlStaffProfileLabelRepository", "workforce.staff_profiles", "where staff_label is not null and (user_id, tenant_id) >",
                    "Retention walks the labelled profiles of every Tenant; the statuses are then asked and erased per Tenant."));

    private static Set<String> tenantTables;

    @BeforeAll
    static void readSchema() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false")).dataSource(source).locations("classpath:db/migration").load().migrate();
        tenantTables = new TreeSet<>(new JdbcTemplate(source).queryForList("""
                SELECT table_schema || '.' || table_name FROM information_schema.columns c
                WHERE column_name = 'tenant_id' AND table_schema NOT IN ('pg_catalog', 'information_schema', 'public')
                  AND EXISTS (SELECT 1 FROM information_schema.tables t WHERE t.table_schema = c.table_schema
                              AND t.table_name = c.table_name AND t.table_type = 'BASE TABLE')
                """, String.class));
    }

    @Test
    void theSchemaHasTenantTablesAndTheReaderFindsStatements() throws IOException {
        assertThat(tenantTables).contains("users.tenant_memberships", "orders.orders", "workforce.staff_profiles");
        assertThat(SqlTextReader.read(MAIN_SOURCES)).hasSizeGreaterThan(100);
    }

    @Test
    void onlyTheTwoMembershipRepositoriesWriteTenantMemberships() throws IOException {
        assertThat(SqlGuards.foreignWriters(SqlTextReader.read(MAIN_SOURCES), "users.tenant_memberships",
                MEMBERSHIP_WRITERS)).isEmpty();
    }

    @Test
    void everyStatementOnATenantTableNamesTheTenantExceptTheListedOnes() throws IOException {
        var unscoped = SqlGuards.unscoped(SqlTextReader.read(MAIN_SOURCES), tenantTables);
        var unlisted = unscoped.stream().filter(use -> EXEMPTIONS.stream().noneMatch(exemption -> covers(exemption, use)))
                .map(use -> use.className() + ":" + use.line() + " " + use.table() + " <- " + use.text())
                .collect(Collectors.toList());
        assertThat(unlisted).as("statements on tenant tables without a Tenant predicate").isEmpty();
        var stale = EXEMPTIONS.stream().filter(exemption -> unscoped.stream().noneMatch(use -> covers(exemption, use)))
                .map(exemption -> exemption.className() + " " + exemption.table() + " " + exemption.fragment()).collect(Collectors.toList());
        assertThat(stale).as("exemptions that are no longer needed").isEmpty();
    }

    @Test
    void aWriterOutsideTheAllowedClassesIsRefused(@TempDir Path directory) throws IOException {
        var texts = SqlTextReader.readSource(directory, "RogueRepository", """
                void run(org.springframework.jdbc.core.JdbcTemplate jdbc) {
                    jdbc.update("UPDATE users.tenant_memberships SET status = 'ACTIVE' WHERE tenant_id = ?", 1);
                }
                """);
        assertThat(SqlGuards.foreignWriters(texts, "users.tenant_memberships", MEMBERSHIP_WRITERS))
                .containsExactly("RogueRepository:3");
        assertThat(SqlGuards.foreignWriters(texts, "users.tenant_memberships", Set.of("RogueRepository"))).isEmpty();
    }

    @Test
    void aReadOfAMembershipEventTableIsNotAMembershipWrite(@TempDir Path directory) throws IOException {
        var texts = SqlTextReader.readSource(directory, "EventWriter", """
                static final String SQL = "INSERT INTO users.tenant_membership_events (tenant_id) VALUES (?)";
                """);
        assertThat(texts).hasSize(1);
        assertThat(SqlGuards.foreignWriters(texts, "users.tenant_memberships", MEMBERSHIP_WRITERS)).isEmpty();
    }

    @Test
    void aStatementWithoutATenantPredicateIsRefused(@TempDir Path directory) throws IOException {
        var texts = SqlTextReader.readSource(directory, "Leaky", """
                static final String TABLE = "orders.orders";
                static final String ALL = "SELECT id FROM " + TABLE + " WHERE id = ?";
                static final String SCOPED = \"\"\"
                        SELECT id FROM orders.orders o
                        JOIN orders.order_items i ON i.tenant_id = o.tenant_id AND i.order_id = o.id
                        WHERE o.tenant_id = ?
                        \"\"\";
                static final String HALF = \"\"\"
                        SELECT id FROM orders.orders o
                        JOIN orders.order_items i ON i.order_id = o.id
                        WHERE o.tenant_id = ?
                        \"\"\";
                static final String INSERT_OK = "INSERT INTO orders.orders (id, tenant_id) VALUES (?, ?)";
                static final String INSERT_LEAK = "INSERT INTO orders.orders (id) VALUES (?)";
                static final String RETURNING_ONLY = "DELETE FROM orders.orders WHERE id = ? RETURNING tenant_id";
                """);
        var leaks = SqlGuards.unscoped(texts, Set.of("orders.orders", "orders.order_items")).stream()
                .map(Unscoped::line).sorted().toList();
        assertThat(leaks).containsExactly(3L, 9L, 15L, 16L);
    }

    @Test
    void anExemptionWithoutAMatchingStatementIsReportedAsStale() {
        var exemption = new Exemption("Gone", "gone.table", "SELECT 1", "no longer used");
        assertThat(List.<Unscoped>of().stream().noneMatch(use -> covers(exemption, use))).isTrue();
    }

    private static boolean covers(Exemption exemption, Unscoped use) {
        return exemption.className().equals(use.className()) && exemption.table().equals(use.table())
                && use.text().contains(exemption.fragment().toLowerCase(java.util.Locale.ROOT));
    }
}
