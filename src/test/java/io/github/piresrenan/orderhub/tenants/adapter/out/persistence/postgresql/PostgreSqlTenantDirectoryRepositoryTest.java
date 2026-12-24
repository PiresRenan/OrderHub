package io.github.piresrenan.orderhub.tenants.adapter.out.persistence.postgresql;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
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

import io.github.piresrenan.orderhub.support.LockWaitHarness;
import io.github.piresrenan.orderhub.tenants.domain.model.Tenant;

/**
 * Why: retry-safe creation rests on one statement, INSERT ... ON CONFLICT (id) DO NOTHING RETURNING (ADR-0024).
 * Scenario: a real PostgreSQL, a row inserted twice, and an uncommitted insert of the same id that a second
 * insert must wait for.
 * Covers: first insert true, repeat false without touching the row, the wait for an uncommitted twin followed by
 * false once it commits, and keyset paging in identifier order.
 * Prevents: a duplicate-key error for a repeated id, a lost update of the stored name and an unordered scan.
 */
@Testcontainers
class PostgreSqlTenantDirectoryRepositoryTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse(
            "postgres:18.6-trixie@sha256:4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
            .asCompatibleSubstituteFor("postgres"));

    private static DriverManagerDataSource dataSource;
    private static JdbcTemplate jdbc;
    private PostgreSqlTenantDirectoryRepository repository;

    @BeforeAll
    static void migrate() {
        dataSource = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void clean() {
        jdbc.update("TRUNCATE TABLE tenants.tenants");
        repository = new PostgreSqlTenantDirectoryRepository(jdbc);
    }

    @Test
    void insertsOnceAndNeverChangesTheStoredRow() {
        var id = UUID.randomUUID();

        assertThat(repository.insertIfAbsent(Tenant.create(id, "First"))).isTrue();
        assertThat(repository.insertIfAbsent(Tenant.create(id, "First"))).isFalse();
        assertThat(repository.insertIfAbsent(Tenant.create(id, "Second"))).isFalse();

        assertThat(repository.find(id)).get().extracting(Tenant::name).isEqualTo("First");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM tenants.tenants", Integer.class)).isEqualTo(1);
    }

    @Test
    void waitsForAnUncommittedTwinThenReportsAbsentInsertion() throws Exception {
        var id = UUID.randomUUID();

        var inserted = LockWaitHarness.runWhileHeld(dataSource,
                holder -> {
                    try (var statement = holder.prepareStatement(
                            "INSERT INTO tenants.tenants (id, name, status) VALUES (?, 'Winner', 'ACTIVE')")) {
                        statement.setObject(1, id);
                        statement.executeUpdate();
                    }
                },
                () -> repository.insertIfAbsent(Tenant.create(id, "Loser")));

        assertThat(inserted).isFalse();
        assertThat(repository.find(id)).get().extracting(Tenant::name).isEqualTo("Winner");
    }

    @Test
    void pagesByIdentifierWithOneExtraRowToDetectTheEnd() {
        var ids = new java.util.ArrayList<UUID>();
        for (var index = 0; index < 5; index++) {
            var id = UUID.randomUUID();
            ids.add(id);
            repository.insertIfAbsent(Tenant.create(id, "Tenant " + index));
        }
        // PostgreSQL orders uuid bytewise, which is the order of the lowercase text and not of UUID.compareTo.
        var sorted = ids.stream().sorted(java.util.Comparator.comparing(UUID::toString)).toList();

        var first = repository.findPage(null, 3);
        var next = repository.findPage(first.getLast().id(), 3);

        assertThat(first).extracting(Tenant::id).containsExactlyElementsOf(sorted.subList(0, 3));
        assertThat(next).extracting(Tenant::id).containsExactlyElementsOf(sorted.subList(3, 5));
        assertThat(repository.findPage(sorted.getLast(), 3)).isEqualTo(List.of());
    }
}
