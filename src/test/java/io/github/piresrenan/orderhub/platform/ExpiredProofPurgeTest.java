package io.github.piresrenan.orderhub.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import io.github.piresrenan.orderhub.support.PostgreSqlTestConfiguration;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * Why: a one-time proof that stays for ever is personal data without a term (ADR-0033).
 * Covers: a started application removes long-expired proofs by itself, keeps the others, and a table that fails
 * neither stops the other two nor goes uncounted.
 * Prevents: a purge that exists and is never run, and one failure silencing every purge.
 */
@SpringBootTest
@Import(PostgreSqlTestConfiguration.class)
@TestPropertySource(properties = {"orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256",
        "orderhub.users.proof-purge.fixed-delay=200ms", "orderhub.customers.proof-purge.fixed-delay=200ms",
        "orderhub.workforce.proof-purge.fixed-delay=200ms"})
class ExpiredProofPurgeTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MeterRegistry meters;

    @Test
    void longExpiredProofsLeaveWithoutAnyoneAskingAndTheOthersStay() throws InterruptedException {
        for (var proofs : ProofRows.values()) {
            proofs.insert(jdbc, "31 days", 3);
            proofs.insert(jdbc, "29 days", 1);
            proofs.insert(jdbc, "-5 minutes", 1);
        }

        for (var proofs : ProofRows.values()) {
            await(() -> proofs.count(jdbc) == 2);
        }
        assertThat(meters.get("orderhub.users.proof.purge.rows").counter().count()).isGreaterThanOrEqualTo(3);
        assertThat(meters.get("orderhub.customers.proof.purge").tag("outcome", "success").counter().count()).isPositive();
        for (var proofs : ProofRows.values()) {
            proofs.clear(jdbc);
        }
    }

    @Test
    void aTableThatFailsDoesNotStopTheOthersAndIsCounted() throws InterruptedException {
        jdbc.execute("CREATE FUNCTION public.probe_refuse() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION 'probe'; END $$");
        jdbc.execute("CREATE TRIGGER aaa_probe BEFORE DELETE ON users.external_identity_link_proofs "
                + "FOR EACH ROW EXECUTE FUNCTION public.probe_refuse()");
        try {
            for (var proofs : ProofRows.values()) {
                proofs.insert(jdbc, "40 days", 1);
            }

            await(() -> ProofRows.CUSTOMERS.count(jdbc) == 0 && ProofRows.WORKFORCE.count(jdbc) == 0);
            await(() -> meters.find("orderhub.users.proof.purge").tag("outcome", "failure").counter() != null);
            assertThat(ProofRows.USERS.count(jdbc)).isEqualTo(1);
        } finally {
            jdbc.execute("DROP TRIGGER aaa_probe ON users.external_identity_link_proofs");
            jdbc.execute("DROP FUNCTION public.probe_refuse()");
        }
        await(() -> ProofRows.USERS.count(jdbc) == 0);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        var deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition reached in time").isLessThan(deadline);
            Thread.sleep(50);
        }
    }
}
