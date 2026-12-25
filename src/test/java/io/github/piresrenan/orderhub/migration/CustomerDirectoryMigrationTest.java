package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Why: V62 to V66 change retained databases that already hold Customer profiles, governed Tenants and roles of their
 * own.
 * Covers: the reference of existing profiles, the validated rules on it, the append-only evidence table, the
 * permissions each existing authority receives, and the refusal when a Tenant already uses the new role code.
 * Prevents: an existing profile without a reference, a governor without the new permissions, authority appearing in a
 * Tenant that had none and a half-applied role vocabulary.
 */
@Testcontainers
class CustomerDirectoryMigrationTest {
    private static final String HISTORY = "classpath:db/migration";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void existingProfilesReceiveAReferenceAndExistingAuthorityTheNewPermissions() {
        var source = database("customer_directory_history");
        flyway(source, "61").migrate();
        var jdbc = new JdbcTemplate(source);
        var governed = tenant(jdbc);
        var ungoverned = tenant(jdbc);
        var governorRole = role(jdbc, governed, "INITIAL_TENANT_GOVERNANCE_V1", "TENANT_GOVERNANCE");
        var ownRole = role(jdbc, ungoverned, "OWN_ROLE", "OPERATIONAL");
        var governor = position(jdbc, governed, "INITIAL_GOVERNANCE_V1", "TENANT_GOVERNANCE");
        var operations = position(jdbc, governed, "OPERATIONS_V1", "OPERATIONAL");
        var customer = UUID.randomUUID();
        jdbc.update("INSERT INTO customers.customer_profiles (tenant_id, customer_id) VALUES (?, ?)", governed, customer);

        flyway(source, "66").migrate();

        assertThat(jdbc.queryForObject("SELECT reference FROM customers.customer_profiles WHERE customer_id = ?",
                String.class, customer)).isEqualTo("legacy-" + customer);
        assertThat(jdbc.queryForObject("SELECT created_at IS NOT NULL FROM customers.customer_profiles "
                + "WHERE customer_id = ?", Boolean.class, customer)).isTrue();
        assertThat(jdbc.queryForObject("SELECT is_nullable FROM information_schema.columns WHERE table_schema = "
                + "'customers' AND table_name = 'customer_profiles' AND column_name = 'reference'", String.class))
                .isEqualTo("NO");
        assertThat(jdbc.queryForObject("SELECT convalidated FROM pg_constraint "
                + "WHERE conname = 'ck_customer_profile_reference'", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT indisvalid AND indisunique FROM pg_index WHERE indexrelid = "
                + "'customers.uq_customer_profile_reference'::regclass", Boolean.class)).isTrue();
        rejected(jdbc, "INSERT INTO customers.customer_profiles (tenant_id, customer_id) VALUES (?, ?)",
                governed, UUID.randomUUID());
        for (var invalid : new String[] {"", "-leading", "two words", "a".repeat(65)}) {
            rejected(jdbc, "UPDATE customers.customer_profiles SET reference = ? WHERE customer_id = ?",
                    invalid, customer);
        }

        assertThat(permissions(jdbc, governorRole)).containsExactly("CUSTOMERS_MANAGE", "CUSTOMERS_VIEW");
        assertThat(ceiling(jdbc, governor)).containsExactly("CUSTOMERS_MANAGE", "CUSTOMERS_VIEW");
        assertThat(ceiling(jdbc, operations)).containsExactly("CUSTOMERS_MANAGE", "CUSTOMERS_VIEW", "ORDERS_VIEW");
        assertThat(permissions(jdbc, ownRole)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workforce.job_positions WHERE tenant_id = ?",
                Integer.class, ungoverned)).isZero();
        assertThat(permissions(jdbc, UUID.fromString("00000000-0000-4000-8000-000000000106"))).containsExactly(
                "CATALOG_VIEW", "CUSTOMERS_MANAGE", "CUSTOMERS_VIEW", "INVENTORY_VIEW", "ORDERS_VIEW");
        assertThat(jdbc.queryForObject("SELECT persona FROM access_control.permissions "
                + "WHERE code = 'CUSTOMER_CATALOG_VIEW'", String.class)).isEqualTo("CUSTOMER");

        jdbc.update("INSERT INTO customers.customer_profile_events (event_id, tenant_id, customer_id, action, "
                + "actor_user_id, correlation_id) VALUES (?, ?, ?, 'ESTABLISHED', ?, ?)",
                UUID.randomUUID(), governed, customer, UUID.randomUUID(), UUID.randomUUID());
        rejected(jdbc, "INSERT INTO customers.customer_profile_events (event_id, tenant_id, customer_id, action, "
                + "actor_user_id, correlation_id) VALUES (?, ?, ?, 'ESTABLISHED', ?, ?)",
                UUID.randomUUID(), governed, customer, UUID.randomUUID(), UUID.randomUUID());
        rejected(jdbc, "UPDATE customers.customer_profile_events SET occurred_at = occurred_at");
        rejected(jdbc, "DELETE FROM customers.customer_profile_events");
        rejected(jdbc, "TRUNCATE customers.customer_profile_events");
    }

    @Test
    void aTenantRoleWithTheNewNameRefusesTheWholeMigration() {
        var source = database("customer_directory_collision");
        flyway(source, "65").migrate();
        var jdbc = new JdbcTemplate(source);
        role(jdbc, tenant(jdbc), "ORDERS_OPERATOR", "OPERATIONAL");

        assertThatThrownBy(() -> flyway(source, "66").migrate()).hasMessageContaining("23505");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM access_control.permissions "
                + "WHERE code = 'CUSTOMERS_VIEW'", Integer.class)).isZero();
    }

    private static void rejected(JdbcTemplate jdbc, String sql, Object... arguments) {
        assertThatThrownBy(() -> jdbc.update(sql, arguments)).as(sql)
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    private static java.util.List<String> permissions(JdbcTemplate jdbc, UUID role) {
        return jdbc.queryForList("SELECT permission_code FROM access_control.role_permissions WHERE role_id = ? "
                + "ORDER BY permission_code COLLATE \"C\"", String.class, role);
    }

    private static java.util.List<String> ceiling(JdbcTemplate jdbc, UUID position) {
        return jdbc.queryForList("SELECT permission_code FROM workforce.job_position_permissions "
                + "WHERE position_id = ? ORDER BY permission_code COLLATE \"C\"", String.class, position);
    }

    private static UUID tenant(JdbcTemplate jdbc) {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO tenants.tenants (id, name, status) VALUES (?, 'Synthetic directory', 'ACTIVE')", id);
        return id;
    }

    private static UUID role(JdbcTemplate jdbc, UUID tenant, String code, String band) {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO access_control.role_definitions (role_id, tenant_id, code, persona, authority_band, "
                + "mutability) VALUES (?, ?, ?, 'STAFF', ?, 'TENANT_CUSTOM')", id, tenant, code, band);
        return id;
    }

    private static UUID position(JdbcTemplate jdbc, UUID tenant, String code, String band) {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO workforce.job_positions (position_id, tenant_id, code, title, authority_band) "
                + "VALUES (?, ?, ?, 'Synthetic position', ?)", id, tenant, code, band);
        return id;
    }

    private static Flyway flyway(DriverManagerDataSource source, String target) {
        return Flyway.configure().dataSource(source).locations(HISTORY).target(target)
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false")).load();
    }

    private static DriverManagerDataSource database(String name) {
        // Names are fixed literals in this test; never accept an external identifier here.
        new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()))
                .execute("CREATE DATABASE " + name);
        return new DriverManagerDataSource("jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/" + name, POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
