package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import io.github.piresrenan.orderhub.support.ConstraintViolations;

/**
 * Why: the database is the last guard of what a Staff label may hold (ADR-0027).
 * Covers: form, length, spacing, at most four digits, and the refusal of controls, signs, invisible and
 * direction characters, by direct writes. The positive rule belongs to the application.
 * Prevents: an e-mail address, a phone or document number or a direction override being stored.
 */
@Testcontainers
class StaffLabelMigrationTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrate() {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).locations("classpath:db/migration")
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false")).load().migrate();
        jdbc = new JdbcTemplate(source);
    }

    @Test
    void acceptedLabelsAreStored() {
        for (var label : new String[] {"A", "Ana Ara\u00FAjo", "O\u2019Neill (night), 2nd-shift. 123",
                "\u092A\u094D\u0930\u093F\u092F\u093E", "\u0645\u062D\u0645\u062F", "x".repeat(80)}) {
            insert(label);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM workforce.staff_profiles", Integer.class)).isEqualTo(6);
    }

    @Test
    void refusedLabelsNameTheConstraint() {
        for (var label : new String[] {"", " Ana", "Ana ", "Ana  Silva", "x".repeat(81), "Arau\u0301jo", "Ana 12345",
                "ana@example", "<b>Ana</b>", "Ana_Silva", "Ana!", "Ana\"", "Ana#", "Ana&", "Ana*", "Ana+", "Ana/", "Ana:",
                "Ana?", "Ana[", "Ana\\", "Ana]", "Ana^", "Ana`", "Ana{", "Ana|", "Ana~", "Ana\u0001", "Ana\u0007",
                "Ana\tSilva", "Ana\u001F", "Ana\u007F", "Ana\u0085", "Ana\u009F", "Ana\u061C", "Ana\u200BSilva",
                "Ana\u200F", "Ana\u2028", "Ana\u202EavlS", "Ana\u2060", "Ana\u2066", "Ana\u206F", "Ana\uFEFF",
                "Ana\uDB40\uDC01", "Ana\uDB40\uDC7F"}) {
            ConstraintViolations.assertViolates("ck_workforce_staff_profile_label", () -> insert(label));
        }
    }

    private static void insert(String label) {
        jdbc.update("INSERT INTO workforce.staff_profiles (staff_id, user_id, tenant_id, status, staff_label) "
                + "VALUES (?, ?, ?, 'ACTIVE', ?)", UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), label);
    }
}
