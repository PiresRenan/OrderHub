package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Why: the OH-028 read model (ADR-0024) needs one column and two indexes, and the indexes are the first built
 * {@code CONCURRENTLY} in this repository.
 * Scenario: a database upgraded through the accepted history to V49 with Staff rows, and a fresh database installed
 * from B44, both then migrated to V52; plus the Flyway transactional lock that a concurrent build cannot share.
 * Covers: the backfill of {@code staff_profiles.created_at} from the CONSUMED evidence, the default for new rows,
 * the exact index definitions, the plans that use them, equivalence of the two paths, the build failing while
 * Flyway holds its transactional lock, and two migrators at once still serializing.
 * Expected: V50-V52 change only the column and the two indexes; both paths end identical.
 * Prevents: an undated Staff row being invented, a rewritten table, a build stuck behind the migrator's own lock
 * and two concurrent migrators applying the same version twice.
 */
@Testcontainers
class AdministrativeReadModelMigrationTest {
    private static final String HISTORY = "classpath:db/migration";
    private static final String BASELINE = "classpath:db/baseline";
    private static final String OPEN_INTENTS = "ix_workforce_provisioning_intents_open";
    private static final String GRANT_SCOPE = "ix_authorization_administrative_grants_scope";
    private static final Map<String, String> NO_TRANSACTIONAL_LOCK = Map.of("flyway.postgresql.transactional.lock", "false");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void upgradedHistoryBackfillsOnlyDatedStaffAndAddsTheTwoIndexes() {
        var source = database("read_model_history");
        flyway(source, "49", false, HISTORY).migrate();
        var jdbc = new JdbcTemplate(source);
        var tenant = UUID.randomUUID(); var dated = UUID.randomUUID(); var undated = UUID.randomUUID();
        var when = "2026-01-02 03:04:05+00";
        jdbc.update("INSERT INTO tenants.tenants (id, name, status) VALUES (?, 'Synthetic read model', 'ACTIVE')", tenant);
        for (var staff : List.of(dated, undated)) {
            jdbc.update("INSERT INTO workforce.staff_profiles (staff_id, user_id, tenant_id, status) VALUES (?, ?, ?, 'ACTIVE')",
                    staff, UUID.randomUUID(), tenant);
        }
        jdbc.update("INSERT INTO workforce.provisioning_events (event_id, tenant_id, intent_id, actor_user_id, subject_user_id, "
                + "staff_id, action, correlation_id, occurred_at) VALUES (?, ?, ?, ?, ?, ?, 'CONSUMED', ?, ?::timestamptz)",
                UUID.randomUUID(), tenant, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), dated,
                UUID.randomUUID(), when);
        var columns = columns(jdbc); var constraints = constraints(jdbc); var indexes = indexes(jdbc);

        var result = flyway(source, "52", false, HISTORY).migrate();

        assertThat(result.migrationsExecuted).isEqualTo(3);
        assertThat(result.targetSchemaVersion).isEqualTo("52");
        assertThat(jdbc.queryForObject("SELECT created_at = ?::timestamptz FROM workforce.staff_profiles WHERE staff_id = ?",
                Boolean.class, when, dated)).isTrue();
        assertThat(jdbc.queryForObject("SELECT created_at IS NULL FROM workforce.staff_profiles WHERE staff_id = ?",
                Boolean.class, undated)).isTrue();
        assertThat(constraints(jdbc)).isEqualTo(constraints);
        assertThat(columns(jdbc)).containsAll(columns).hasSize(columns.size() + 1);
        assertThat(indexes(jdbc)).containsAll(indexes).hasSize(indexes.size() + 2);
        assertNewSchema(jdbc);
        flyway(source, "52", false, HISTORY).validate();
    }

    @Test
    void freshBaselineInstallationReachesTheSameSchemaAndTheIndexesServeTheirScans() {
        var source = database("read_model_fresh");
        var result = flyway(source, "52", false, HISTORY, BASELINE).migrate();
        var jdbc = new JdbcTemplate(source);
        assertThat(result.targetSchemaVersion).isEqualTo("52");
        assertThat(jdbc.queryForList("SELECT version FROM public.flyway_schema_history ORDER BY installed_rank")
                .stream().map(row -> row.get("version")).toList())
                .contains("44", "50", "51", "52");
        assertNewSchema(jdbc);
        assertThat(plan(jdbc, """
                EXPLAIN SELECT intent_id FROM workforce.staff_provisioning_intents
                WHERE tenant_id = '00000000-0000-0000-0000-000000000001' AND consumed_at IS NULL AND cancelled_at IS NULL
                  AND intent_id > '00000000-0000-0000-0000-000000000002' ORDER BY intent_id LIMIT 51
                """)).contains(OPEN_INTENTS).doesNotContain("Sort");
        assertThat(plan(jdbc, """
                EXPLAIN SELECT user_id FROM access_control.administrative_grants
                WHERE scope_type = 'ORGANIZATION' AND scope_id = '00000000-0000-0000-0000-000000000001'
                  AND user_id > '00000000-0000-0000-0000-000000000002' ORDER BY user_id LIMIT 51
                """)).contains(GRANT_SCOPE).doesNotContain("Sort");
        flyway(source, "52", false, HISTORY, BASELINE).validate();
    }

    @Test
    void theConcurrentBuildFailsWhileFlywayHoldsItsTransactionalLockAndSucceedsWithoutIt() {
        var held = database("read_model_lock_held");
        flyway(held, "50", false, HISTORY).migrate();
        // The migrator's own lock transaction stays open, and the build waits for it until lock_timeout expires.
        assertThatThrownBy(() -> flyway(held, "52", true, HISTORY).migrate())
                .isInstanceOf(FlywayException.class).hasMessageContaining("55P03");
        var freed = database("read_model_lock_free");
        flyway(freed, "50", false, HISTORY).migrate();
        assertThat(flyway(freed, "52", false, HISTORY).migrate().migrationsExecuted).isEqualTo(2);
    }

    @Test
    void twoMigratorsAtTheSameTimeStillWaitForEachOther() throws Exception {
        var source = database("read_model_two_migrators");
        flyway(source, "49", false, HISTORY).migrate();
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> migrate = () -> flyway(source, "52", false, HISTORY).migrate().migrationsExecuted;
            var first = pool.submit(migrate); var second = pool.submit(migrate);
            // One migrator applies the three versions and the other finds nothing left, never a repeat or a failure.
            assertThat(first.get() + second.get()).isEqualTo(3);
        } finally {
            pool.shutdownNow();
        }
        var jdbc = new JdbcTemplate(source);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public.flyway_schema_history WHERE version IN ('50', '51', '52')",
                Integer.class)).isEqualTo(3);
        assertNewSchema(new JdbcTemplate(source));
    }

    private static void assertNewSchema(JdbcTemplate jdbc) {
        assertThat(jdbc.queryForList("SELECT is_nullable, column_default, data_type FROM information_schema.columns "
                + "WHERE table_schema = 'workforce' AND table_name = 'staff_profiles' AND column_name = 'created_at'"))
                .containsExactly(Map.of("is_nullable", "YES", "column_default", "CURRENT_TIMESTAMP",
                        "data_type", "timestamp with time zone"));
        assertThat(definition(jdbc, "workforce", OPEN_INTENTS)).isEqualTo("CREATE INDEX " + OPEN_INTENTS
                + " ON workforce.staff_provisioning_intents USING btree (tenant_id, intent_id)"
                + " WHERE ((consumed_at IS NULL) AND (cancelled_at IS NULL))");
        assertThat(definition(jdbc, "access_control", GRANT_SCOPE)).isEqualTo("CREATE INDEX " + GRANT_SCOPE
                + " ON access_control.administrative_grants USING btree (scope_type, scope_id, user_id)");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_index WHERE NOT indisvalid", Integer.class)).isZero();
    }

    private static Flyway flyway(DriverManagerDataSource source, String target, boolean transactionalLock, String... locations) {
        var configuration = Flyway.configure().dataSource(source).locations(locations).target(target);
        if (!transactionalLock) {
            configuration.configuration(NO_TRANSACTIONAL_LOCK);
        }
        return configuration.load();
    }

    private static String definition(JdbcTemplate jdbc, String schema, String index) {
        return jdbc.queryForObject("SELECT indexdef FROM pg_indexes WHERE schemaname = ? AND indexname = ?", String.class, schema, index);
    }

    private static String plan(JdbcTemplate jdbc, String sql) {
        // Tiny tables favor sequential scans; disabling them asks whether the index is usable for the shape.
        return jdbc.execute((java.sql.Connection connection) -> {
            try (var statement = connection.createStatement()) {
                statement.execute("SET enable_seqscan = off");
                var lines = new StringBuilder();
                try (var rows = statement.executeQuery(sql)) {
                    while (rows.next()) { lines.append(rows.getString(1)).append('\n'); }
                }
                return lines.toString();
            }
        });
    }

    private static List<Map<String, Object>> indexes(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT schemaname, tablename, indexname, indexdef FROM pg_indexes "
                + "WHERE schemaname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1, 2, 3");
    }

    private static List<Map<String, Object>> columns(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT table_schema, table_name, column_name, data_type, is_nullable, column_default "
                + "FROM information_schema.columns WHERE table_schema NOT IN ('pg_catalog', 'information_schema') "
                + "AND table_name <> 'flyway_schema_history' ORDER BY 1, 2, 3");
    }

    private static List<Map<String, Object>> constraints(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT n.nspname, c.relname, k.conname, pg_catalog.pg_get_constraintdef(k.oid, true) AS def "
                + "FROM pg_catalog.pg_constraint k JOIN pg_catalog.pg_class c ON c.oid = k.conrelid "
                + "JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace "
                + "WHERE n.nspname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1, 2, 3");
    }

    private static DriverManagerDataSource database(String name) {
        var admin = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        // Names are fixed literals in this test; never accept an external identifier here.
        if (!name.matches("[a-z_]+")) { throw new IllegalArgumentException("Invalid test database name"); }
        new JdbcTemplate(admin).execute("CREATE DATABASE " + name);
        return new DriverManagerDataSource("jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/" + name, POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
