package io.github.piresrenan.orderhub.organizations.adapter.out.persistence.postgresql;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.piresrenan.orderhub.support.ConstraintViolations;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class OrganizationSchemaConstraintsTest {

    private static final DockerImageName POSTGRES_IMAGE =
            DockerImageName.parse(
                    "postgres:18.6-trixie@sha256:"
                            + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres");

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(POSTGRES_IMAGE);

    static {
        POSTGRES.withDatabaseName("orderhub_test")
                .withUsername("orderhub_test")
                .withPassword("synthetic-test-password");
    }

    private static JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void migrateSchema() {

        var dataSource =
                new DriverManagerDataSource(
                        POSTGRES.getJdbcUrl(),
                        POSTGRES.getUsername(),
                        POSTGRES.getPassword());

        Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();

        jdbcTemplate =
                new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void clearOrganizations() {

        jdbcTemplate.update(
                """
                TRUNCATE TABLE
                    organizations.tenant_placements,
                    organizations.organizations
                """);
    }

    @Test
    void databaseRequiresOrganizationStatus() {

        ConstraintViolations.assertViolates("organizations.status", () ->
                jdbcTemplate.update(
                        """
                        INSERT INTO organizations.organizations (
                            id,
                            name,
                            status
                        )
                        VALUES (?, ?, ?)
                        """,
                        UUID.randomUUID(),
                        "Acme Group",
                        null));
    }

    @Test
    void databaseRejectsUnknownOrganizationStatus() {

        ConstraintViolations.assertViolates("ck_organizations_status", () ->
                jdbcTemplate.update(
                        """
                        INSERT INTO organizations.organizations (
                            id,
                            name,
                            status
                        )
                        VALUES (?, ?, ?)
                        """,
                        UUID.randomUUID(),
                        "Acme Group",
                        "UNKNOWN"));
    }

    @Test
    void databaseRejectsBlankOrganizationName() {

        ConstraintViolations.assertViolates("ck_organizations_name_normalized", () ->
                insertOrganization(
                        "   ",
                        "ACTIVE"));
    }

    @Test
    void databaseRejectsNonCanonicalOrganizationName() {

        ConstraintViolations.assertViolates("ck_organizations_name_normalized", () ->
                insertOrganization(
                        " Acme Group ",
                        "ACTIVE"));
    }

    @Test
    void databaseRejectsOrganizationNameBeyondCodePointLimit() {

        var tooLongName =
                "x".repeat(
                        121);

        ConstraintViolations.assertViolates("ck_organizations_name_length", () ->
                insertOrganization(
                        tooLongName,
                        "ACTIVE"));
    }

    @Test
    void statusColumnHasNoImplicitDefault() {

        var columnDefault =
                jdbcTemplate.queryForObject(
                        """
                        SELECT column_default
                        FROM information_schema.columns
                        WHERE table_schema = 'organizations'
                          AND table_name = 'organizations'
                          AND column_name = 'status'
                        """,
                        String.class);

        assertThat(columnDefault)
                .isNull();
    }

    private void insertOrganization(
            String name,
            String status) {

        jdbcTemplate.update(
                """
                INSERT INTO organizations.organizations (
                    id,
                    name,
                    status
                )
                VALUES (?, ?, ?)
                """,
                UUID.randomUUID(),
                name,
                status);
    }
}
