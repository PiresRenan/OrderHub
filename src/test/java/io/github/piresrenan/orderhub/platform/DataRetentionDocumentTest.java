package io.github.piresrenan.orderhub.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Why: a table that nobody classified keeps personal data without a term (ADR-0033).
 * Covers: the tables of the migrated database against the rows of the data retention list, in both directions.
 * Prevents: a new table without a row, and a row for a table that no longer exists.
 */
@Testcontainers
class DataRetentionDocumentTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void theListNamesExactlyTheTablesOfTheMigratedDatabase() throws IOException {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration", "classpath:db/baseline")
                .configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false")).load().migrate();
        var tables = new TreeSet<>(new JdbcTemplate(new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())).queryForList(
                "SELECT schemaname || '.' || tablename FROM pg_tables "
                        + "WHERE schemaname NOT IN ('pg_catalog', 'information_schema')", String.class));

        var listed = new TreeSet<String>();
        var row = Pattern.compile("^\\| `([a-z_]+\\.[a-z_]+)` \\|");
        for (var line : Files.readAllLines(Path.of("docs", "operations", "data-retention.md"))) {
            var match = row.matcher(line);
            if (match.find()) {
                assertThat(listed.add(match.group(1))).as("listed once: %s", match.group(1)).isTrue();
            }
        }

        assertThat(listed).isEqualTo(tables);
    }
}
