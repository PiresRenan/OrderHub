package io.github.piresrenan.orderhub.support;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Why: a test that names a constraint is only as strong as the helper that compares the name.
 * Covers: the accepted violation, a different constraint, a missing refusal, a failure that is not an integrity
 * violation, and the table.column name of a not-null violation.
 * Prevents: a helper that passes for any exception, which is what the generic assertion did.
 */
@Testcontainers
class ConstraintViolationsTest {

    private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse(
            "postgres:18.6-trixie@sha256:4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
            .asCompatibleSubstituteFor("postgres");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName("orderhub_test").withUsername("orderhub_test").withPassword("synthetic-test-password");

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void createTable() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        jdbc.execute("""
                CREATE TABLE probe (
                    id integer PRIMARY KEY,
                    amount integer NOT NULL,
                    CONSTRAINT ck_probe_amount CHECK (amount > 0)
                )
                """);
    }

    @Test
    void acceptsTheNamedCheckConstraint() {
        ConstraintViolations.assertViolates("ck_probe_amount", () -> jdbc.update("INSERT INTO probe VALUES (1, -1)"));
    }

    @Test
    void acceptsTheNamedPrimaryKey() {
        jdbc.update("INSERT INTO probe VALUES (2, 5)");
        ConstraintViolations.assertViolates("probe_pkey", () -> jdbc.update("INSERT INTO probe VALUES (2, 5)"));
    }

    @Test
    void namesANotNullViolationAfterItsTableAndColumn() {
        ConstraintViolations.assertViolates("probe.amount", () -> jdbc.update("INSERT INTO probe VALUES (3, NULL)"));
    }

    @Test
    void refusesADifferentConstraint() {
        assertThatThrownBy(() -> ConstraintViolations.assertViolates("probe_pkey", () -> jdbc.update("INSERT INTO probe VALUES (4, -1)")))
                .isInstanceOf(AssertionError.class).hasMessageContaining("ck_probe_amount");
    }

    @Test
    void refusesAStatementThatIsAccepted() {
        assertThatThrownBy(() -> ConstraintViolations.assertViolates("ck_probe_amount", () -> jdbc.update("INSERT INTO probe VALUES (5, 5)")))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void refusesAFailureThatIsNotAnIntegrityViolation() {
        assertThatThrownBy(() -> ConstraintViolations.assertViolates("ck_probe_amount", () -> jdbc.update("INSERT INTO probe VALUES (6, 1, 1)")))
                .isInstanceOf(AssertionError.class);
    }
}
