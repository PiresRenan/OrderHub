package io.github.piresrenan.orderhub.users.adapter.out.persistence.postgresql;

import static org.assertj.core.api.Assertions.assertThat;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class UserMigrationTest {

  private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse(
      "postgres:18.6-trixie@sha256:"
          + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
      .asCompatibleSubstituteFor("postgres");

  @Container
  private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE);

  static {
      POSTGRES.withDatabaseName("orderhub_test")
      .withUsername("orderhub_test")
      .withPassword("synthetic-test-password");
  }

  @Test
  void migratesEmptyDatabaseIntoUsersSchema() {
    // Why: the complete database must be reconstructible from immutable Flyway
    // history including the external identity binding migration.
    // Covers: cumulative V1 through V5 execution plus Users-owned tables required
    // for internal identity, Tenant membership and external identity binding.
    // Prevents: Users persistence depending on manual database preparation,
    // modification of accepted migrations or omission of external identity storage.

    var dataSource = new DriverManagerDataSource(
        POSTGRES.getJdbcUrl(),
        POSTGRES.getUsername(),
        POSTGRES.getPassword());

    Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false"))
        .dataSource(dataSource)
        .locations("classpath:db/migration")
        .load()
        .migrate();

    var jdbcTemplate = new JdbcTemplate(dataSource);

    var requiredMigrationsApplied = jdbcTemplate.queryForObject("""
        SELECT COUNT(*)
        FROM public.flyway_schema_history
        WHERE version IN ('1', '2', '3', '4', '5')
          AND success = TRUE
        """,
        Integer.class);

    var usersSchemaExists = jdbcTemplate.queryForObject("""
        SELECT EXISTS (
            SELECT 1
            FROM information_schema.schemata
            WHERE schema_name = 'users'
        )
        """,
        Boolean.class);

    var usersTableExists = jdbcTemplate.queryForObject("""
        SELECT EXISTS (
            SELECT 1
            FROM information_schema.tables
            WHERE table_schema = 'users'
              AND table_name = 'users'
        )
        """,
        Boolean.class);
    var membershipsTableExists = jdbcTemplate.queryForObject("""
        SELECT EXISTS (
            SELECT 1
            FROM information_schema.tables
            WHERE table_schema = 'users'
              AND table_name = 'tenant_memberships'
        )
        """,
        Boolean.class);

    var externalIdentityBindingsTableExists = jdbcTemplate.queryForObject("""
        SELECT EXISTS (
            SELECT 1
            FROM information_schema.tables
            WHERE table_schema = 'users'
              AND table_name = 'external_identity_bindings'
        )
        """,
        Boolean.class);

    assertThat(requiredMigrationsApplied)
        .isEqualTo(5);

    assertThat(usersSchemaExists)
        .isTrue();

    assertThat(usersTableExists)
        .isTrue();

    assertThat(membershipsTableExists)
        .isTrue();

    assertThat(externalIdentityBindingsTableExists)
        .isTrue();
  }
}
