package io.github.piresrenan.orderhub.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Why: a proof that someone may still be consuming must not disappear, whoever asks (ADR-0033).
 * Covers: the 24 hour refusal of the database, two purges that do not wait for each other and the plan of the purge
 * with many proofs.
 * Prevents: deleting a live or recently expired proof, a purge that blocks another replica and a full scan.
 */
@Testcontainers
class ProofDeletionRulesTest {

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    private static DriverManagerDataSource source;
    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrate() {
        Flyway.configure().dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration", "classpath:db/baseline")
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false")).load().migrate();
        source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
    }

    @Test
    void theDatabaseRefusesToDeleteAProofThatHasNotBeenExpiredForADay() {
        for (var proofs : ProofRows.values()) {
            for (var age : new String[] {"-5 minutes", "23 hours"}) {
                proofs.clear(jdbc);
                proofs.insert(jdbc, age, 1);
                assertThatThrownBy(() -> jdbc.update("DELETE FROM " + proofs.table)).as(proofs.table + " " + age)
                        .hasStackTraceContaining("only 24 hours after it expired");
            }
            proofs.clear(jdbc);
            proofs.insert(jdbc, "25 hours", 1);
            assertThat(jdbc.update("DELETE FROM " + proofs.table)).isEqualTo(1);
        }
    }

    @Test
    void aPurgeDoesNotWaitForTheProofsAnotherOneHolds() throws Exception {
        for (var proofs : ProofRows.values()) {
            proofs.clear(jdbc);
            proofs.insert(jdbc, "40 days", 2);
            try (var held = source.getConnection()) {
                held.setAutoCommit(false);
                try (var statement = held.createStatement()) {
                    statement.execute("SELECT 1 FROM " + proofs.table + " LIMIT 1 FOR UPDATE");
                }
                try (var other = source.getConnection()) {
                    var second = new JdbcTemplate(new org.springframework.jdbc.datasource.SingleConnectionDataSource(other, true));
                    second.execute("SET lock_timeout = '2s'");
                    assertThat(purgeOf(proofs, second)).isEqualTo(1);
                }
                held.rollback();
            }
            proofs.clear(jdbc);
        }
    }

    @Test
    void thePurgeOfAHundredThousandProofsUsesTheExpiryIndex() {
        for (var proofs : ProofRows.values()) {
            proofs.clear(jdbc);
            proofs.insert(jdbc, "2 days", 99_000);
            proofs.insert(jdbc, "40 days", 1_000);
            jdbc.execute("ANALYZE " + proofs.table);
            var plan = String.join("\n", jdbc.queryForList("EXPLAIN SELECT " + proofs.key + " FROM " + proofs.table
                    + " WHERE expires_at < now() - interval '30 days' ORDER BY expires_at LIMIT 500 "
                    + "FOR UPDATE SKIP LOCKED", String.class));
            assertThat(plan).contains("_expiry").doesNotContain("Seq Scan");
            proofs.clear(jdbc);
        }
    }

    private static int purgeOf(ProofRows proofs, JdbcTemplate jdbc) {
        return switch (proofs) {
            case USERS -> new io.github.piresrenan.orderhub.users.adapter.out.persistence.postgresql
                    .PostgreSqlExpiredIdentityLinkProofRepository(jdbc).deleteBatch(10);
            case CUSTOMERS -> new io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql
                    .PostgreSqlExpiredCustomerLinkProofRepository(jdbc).deleteBatch(10);
            case WORKFORCE -> new io.github.piresrenan.orderhub.workforce.adapter.out.persistence.postgresql
                    .PostgreSqlExpiredStaffProofRepository(jdbc).deleteBatch(10);
        };
    }
}
