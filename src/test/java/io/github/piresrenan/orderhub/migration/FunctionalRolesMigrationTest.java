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
 * Why: V55 adds data to retained databases, where a Tenant may already hold one of the new names.
 * Covers: the operations position of every Tenant that has the governor position, none elsewhere, and the refusal
 * of the whole migration when a Tenant already uses a new role code.
 * Prevents: an existing Tenant left without a least-privilege position and a half-applied role vocabulary.
 */
@Testcontainers
class FunctionalRolesMigrationTest {
    private static final String HISTORY = "classpath:db/migration";

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void onlyTenantsWithTheGovernorPositionReceiveTheOperationsPosition() {
        var source = database("functional_roles_history");
        flyway(source, "54").migrate();
        var jdbc = new JdbcTemplate(source);
        var governed = tenant(jdbc);
        var empty = tenant(jdbc);
        jdbc.update("INSERT INTO workforce.job_positions (position_id, tenant_id, code, title, authority_band) "
                + "VALUES (?, ?, 'INITIAL_GOVERNANCE_V1', 'Initial Tenant governor', 'TENANT_GOVERNANCE')", UUID.randomUUID(), governed);

        flyway(source, "55").migrate();

        assertThat(count(jdbc, "workforce.departments", governed)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workforce.job_position_permissions WHERE tenant_id = ?",
                Integer.class, governed)).isEqualTo(8);
        assertThat(count(jdbc, "workforce.departments", empty)).isZero();
        assertThat(count(jdbc, "workforce.job_positions", empty)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM access_control.role_definitions WHERE tenant_id IS NULL",
                Integer.class)).isEqualTo(5);
    }

    @Test
    void aTenantRoleWithOneOfTheNewNamesRefusesTheWholeMigration() {
        var source = database("functional_roles_collision");
        flyway(source, "54").migrate();
        var jdbc = new JdbcTemplate(source);
        jdbc.update("INSERT INTO access_control.role_definitions (role_id, tenant_id, code, persona, authority_band, mutability) "
                + "VALUES (?, ?, 'AUDITOR', 'STAFF', 'OPERATIONAL', 'TENANT_CUSTOM')", UUID.randomUUID(), tenant(jdbc));

        assertThatThrownBy(() -> flyway(source, "55").migrate()).hasMessageContaining("23505")
                .hasMessageContaining("Role code is already reserved by another authorization namespace");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM access_control.role_definitions WHERE tenant_id IS NULL",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public.flyway_schema_history WHERE version = '55'",
                Integer.class)).isZero();
    }

    private static UUID tenant(JdbcTemplate jdbc) {
        var id = UUID.randomUUID();
        jdbc.update("INSERT INTO tenants.tenants (id, name, status) VALUES (?, 'Synthetic functional roles', 'ACTIVE')", id);
        return id;
    }

    private static int count(JdbcTemplate jdbc, String table, UUID tenant) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE tenant_id = ?", Integer.class, tenant);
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
