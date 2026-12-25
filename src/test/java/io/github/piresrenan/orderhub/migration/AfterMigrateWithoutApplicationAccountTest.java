package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Why: a database without the application account (development, most tests) must still migrate (#68, OH-034).
 * Scenario: a PostgreSQL cluster where {@code roles.sql} never ran.
 * Covers: the migration succeeds and the callback only warns.
 * Prevents: a callback that fails or changes privileges when the account is missing.
 */
@Testcontainers
class AfterMigrateWithoutApplicationAccountTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void migrationPassesAndTheCallbackOnlyWarns() throws Exception {
        var result = Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false")).dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration", "classpath:db/baseline").load().migrate();
        assertThat(result.success).isTrue();
        assertThat(result.targetSchemaVersion).isEqualTo("57");

        try (var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement();
                var script = getClass().getClassLoader().getResourceAsStream("db/migration/afterMigrate.sql")) {
            statement.execute(new String(script.readAllBytes(), StandardCharsets.UTF_8));
            var warning = statement.getWarnings();
            assertThat(warning == null).isFalse();
            assertThat(warning.getMessage()).contains("orderhub_app does not exist");
            assertThat(warning.getNextWarning() == null).isTrue();
        } catch (SQLException exception) {
            throw new AssertionError("The callback must not fail without the account", exception);
        }
    }
}
