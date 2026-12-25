package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.testcontainers.postgresql.PostgreSQLContainer;

import io.github.piresrenan.orderhub.OrderHubApplication;
import io.github.piresrenan.orderhub.privacy.adapter.in.command.ErasePersonCommand;
import io.github.piresrenan.orderhub.support.DatabaseAccounts;
import io.github.piresrenan.orderhub.users.application.port.in.ResolveExternalIdentityQuery;
import io.github.piresrenan.orderhub.users.application.port.in.ResolveOrCreateExternalUserUseCase;

/**
 * Why: the erasure of a person must remove what identifies the person, all or nothing, and nothing else (ADR-0033).
 * Covers: the erase-person command against the seeded database: refusals, a failure in the middle, a complete erasure
 * of a person with two identities and two Tenants, the repetition, the return of the same pair and the accounts.
 * Prevents: erasing someone who still has authority, a partial erasure and a trace of the pair.
 */
@ExtendWith(OutputCaptureExtension.class)
class SeededPersonErasureE2ETest {
    private static final String PERSONA = "multi-tenant-staff";
    private static final String LABEL = "Zyxsentinel Label";
    private static SeededE2E e2e;

    @BeforeAll
    static void start() throws Exception {
        e2e = SeededE2E.start();
    }

    @AfterAll
    static void stop() {
        if (e2e != null) e2e.close();
    }

    @Test
    void aPersonIsErasedCompletelyOrNotAtAll(CapturedOutput output) throws Exception {
        var user = UUID.fromString(e2e.user(PERSONA));
        var proof = e2e.call("POST", "/identity/external-link-proofs", PERSONA, null, SeededE2E.operation(), 200);
        e2e.call("POST", "/identity/bootstrap/external-links", "unbound", null,
                Map.of("credential", proof.get("credential").asString()), 200);
        e2e.call("POST", "/identity/external-link-proofs", PERSONA, null, SeededE2E.operation(), 200);
        e2e.jdbc.update("UPDATE workforce.staff_profiles SET staff_label = ? WHERE user_id = ?", LABEL, user);
        e2e.jdbc.update("INSERT INTO analytics.subject_pseudonyms (tenant_id, operational_subject_id, analytical_subject_key) "
                + "SELECT tenant_id, staff_id, gen_random_uuid() FROM workforce.staff_profiles WHERE user_id = ? "
                + "ON CONFLICT DO NOTHING", user);
        var subjects = List.of(DevelopmentIssuer.subject(PERSONA), DevelopmentIssuer.subject("unbound"));
        assertThat(count("users.tenant_memberships WHERE user_id = '" + user + "'")).isEqualTo(2);

        assertThat(erase(user + "\n")).isEqualTo("ERASE_PERSON: MEMBERSHIP_NOT_ENDED");
        e2e.jdbc.update("UPDATE users.tenant_memberships SET status = 'TERMINATED' WHERE user_id = ?", user);
        e2e.jdbc.update("UPDATE users.tenant_memberships SET status = 'SUSPENDED' WHERE ctid = "
                + "(SELECT ctid FROM users.tenant_memberships WHERE user_id = ? LIMIT 1)", user);
        assertThat(erase(user + "\n")).isEqualTo("ERASE_PERSON: MEMBERSHIP_NOT_ENDED");
        e2e.jdbc.update("UPDATE users.tenant_memberships SET status = 'TERMINATED' WHERE user_id = ?", user);
        e2e.jdbc.update("DELETE FROM access_control.administrative_grants WHERE user_id = ?", user);
        for (var scope : List.of("PLATFORM", "ORGANIZATION")) {
            assertThat(e2e.jdbc.update("INSERT INTO access_control.administrative_grants "
                    + "(grant_id, user_id, scope_type, scope_id, permission_code) SELECT gen_random_uuid(), ?, scope_type, "
                    + "scope_id, permission_code FROM access_control.administrative_grants WHERE scope_type = ? LIMIT 1",
                    user, scope)).as(scope).isEqualTo(1);
            assertThat(erase(user + "\n")).as(scope).isEqualTo("ERASE_PERSON: ADMINISTRATIVE_GRANT");
            e2e.jdbc.update("DELETE FROM access_control.administrative_grants WHERE user_id = ?", user);
        }
        assertUntouched(user);

        e2e.jdbc.execute("CREATE FUNCTION public.probe_refuse() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION 'probe'; END $$");
        e2e.jdbc.execute("CREATE TRIGGER aaa_probe BEFORE DELETE ON analytics.subject_pseudonyms "
                + "FOR EACH ROW EXECUTE FUNCTION public.probe_refuse()");
        assertThat(erase(user + "\n")).isEqualTo("ERASE_PERSON: PERSISTENCE_FAILURE");
        assertUntouched(user);
        e2e.jdbc.execute("DROP TRIGGER aaa_probe ON analytics.subject_pseudonyms");
        e2e.jdbc.execute("DROP FUNCTION public.probe_refuse()");

        assertThat(run(user + "\n", DatabaseAccounts.APP, DatabaseAccounts.APP_PASSWORD))
                .isEqualTo("ERASE_PERSON: PERSISTENCE_FAILURE");
        assertUntouched(user);
        assertThat(erase("not-an-identifier\n")).isEqualTo("ERASE_PERSON: INVALID_INPUT");
        assertThat(erase("a\nb\nc\n")).isEqualTo("ERASE_PERSON: INVALID_INPUT");
        assertThat(erase(UUID.randomUUID() + "\n")).isEqualTo("ERASE_PERSON: UNKNOWN_PERSON");

        System.out.println("BEFORE " + counts(user));
        var before = output.getAll().length();
        var receipt = erase(e2e.issuer + "\n" + subjects.getFirst() + "\n");
        var duringCommand = output.getAll().substring(before);
        System.out.println("RECEIPT " + receipt);
        System.out.println("AFTER " + counts(user));

        assertThat(receipt).matches("ERASE_PERSON: ERASED userId=" + user
                + " erasedAt=\\S+ identities=2 pseudonyms=[1-9]\\d* proofs=1 labels=[1-9]\\d*");
        assertThat(duringCommand).isEmpty();
        assertThat(count("users.external_identity_bindings WHERE user_id = '" + user
                + "' AND issuer = 'urn:orderhub:erased' AND subject = binding_id::text AND NOT active")).isEqualTo(2);
        assertThat(count("users.person_erasure_events WHERE user_id = '" + user + "'")).isEqualTo(1);
        var again = erase(user + "\n");
        assertThat(again).isEqualTo(receipt.replaceAll(" identities=.*", "")
                + " identities=0 pseudonyms=0 proofs=0 labels=0");
        assertThat(count("users.person_erasure_events WHERE user_id = '" + user + "'")).isEqualTo(1);
        for (var table : e2e.jdbc.queryForList("SELECT quote_ident(schemaname) || '.' || quote_ident(tablename) "
                + "FROM pg_tables WHERE schemaname NOT IN ('pg_catalog', 'information_schema')", String.class)) {
            for (var sentinel : List.of(subjects.get(0), subjects.get(1), LABEL)) {
                assertThat(e2e.jdbc.queryForObject("SELECT count(*) FROM " + table + " AS t WHERE t::text LIKE ?",
                        Integer.class, "%" + sentinel + "%")).as(table).isZero();
            }
        }
        assertThat(erase(e2e.issuer + "\n" + subjects.getFirst() + "\n")).isEqualTo("ERASE_PERSON: UNKNOWN_PERSON");

        theDatabaseNeverLetsTheErasureBeUndone(user);

        e2e.call("GET", "/identity/external-accounts", PERSONA, null, null, 401);
        var newcomer = e2e.bean(ResolveOrCreateExternalUserUseCase.class)
                .resolveOrCreate(new ResolveExternalIdentityQuery(e2e.issuer, subjects.getFirst())).userId();
        assertThat(newcomer).isNotEqualTo(user);
        for (var table : List.of("users.tenant_memberships", "access_control.administrative_grants",
                "access_control.role_assignments", "workforce.staff_profiles", "customers.customer_account_bindings")) {
            assertThat(count(table + " WHERE user_id = '" + newcomer + "'")).as(table).isZero();
        }
    }

    private void theDatabaseNeverLetsTheErasureBeUndone(UUID user) throws SQLException {
        var erased = " WHERE user_id = '" + user + "'";
        for (var change : List.of("issuer = 'https://back.test'", "active = TRUE", "subject = 'back'")) {
            assertThat(sqlState(e2e.jdbc.getDataSource(), "UPDATE users.external_identity_bindings SET " + change + erased))
                    .as(change).isEqualTo("23514");
        }
        var others = " WHERE issuer <> 'urn:orderhub:erased'";
        assertThat(sqlState(e2e.jdbc.getDataSource(), "UPDATE users.external_identity_bindings SET subject = 'x'" + others))
                .isEqualTo("23514");
        assertThat(sqlState(e2e.applicationDataSource(), "UPDATE users.external_identity_bindings SET issuer = "
                + "'urn:orderhub:erased', subject = binding_id::text, active = FALSE" + others)).isEqualTo("42501");
    }

    private static String sqlState(javax.sql.DataSource source, String sql) throws SQLException {
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
            return null;
        } catch (SQLException refused) {
            return refused.getSQLState();
        }
    }

    private void assertUntouched(UUID user) {
        assertThat(count("users.external_identity_bindings WHERE user_id = '" + user
                + "' AND active AND issuer <> 'urn:orderhub:erased'")).isEqualTo(2);
        assertThat(count("users.person_erasure_events WHERE user_id = '" + user + "'")).isZero();
        assertThat(count("users.external_identity_link_proofs WHERE user_id = '" + user
                + "' AND consumed_at IS NULL AND cancelled_at IS NULL")).isEqualTo(1);
        assertThat(count("workforce.staff_profiles WHERE user_id = '" + user + "' AND staff_label IS NOT NULL")).isPositive();
    }

    private String counts(UUID user) {
        var mine = " WHERE user_id = '" + user + "'";
        return "identified_bindings=" + count("users.external_identity_bindings" + mine + " AND issuer <> 'urn:orderhub:erased'")
                + " pseudonyms=" + count("analytics.subject_pseudonyms WHERE operational_subject_id IN "
                        + "(SELECT staff_id FROM workforce.staff_profiles" + mine + ")")
                + " pending_proofs=" + count("users.external_identity_link_proofs" + mine
                        + " AND consumed_at IS NULL AND cancelled_at IS NULL")
                + " labels=" + count("workforce.staff_profiles" + mine + " AND staff_label IS NOT NULL")
                + " erased_evidence=" + count("users.person_erasure_events" + mine);
    }

    private int count(String from) {
        return e2e.jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
    }

    private static String erase(String request) {
        return run(request, DatabaseAccounts.OWNER, DatabaseAccounts.OWNER_PASSWORD);
    }

    private static String run(String request, String account, String password) {
        var out = new ByteArrayOutputStream();
        ErasePersonCommand.run(OrderHubApplication.class, new String[] {
                "--spring.datasource.url=" + e2e.bean(PostgreSQLContainer.class).getJdbcUrl(),
                "--spring.datasource.username=" + account,
                "--spring.datasource.password=" + password,
                "--orderhub.security.jwt.token-profile=GENERIC",
                "--orderhub.security.jwt.algorithms=RS256",
                "--orderhub.security.jwt.issuer=" + e2e.issuer,
                "--orderhub.security.jwt.audience=orderhub-api-test",
                "--orderhub.security.jwt.jwk-set-uri=http://127.0.0.1:1/test-only-jwks"
        }, new ByteArrayInputStream(request.getBytes(StandardCharsets.UTF_8)),
                new PrintStream(out, true, StandardCharsets.UTF_8));
        return out.toString(StandardCharsets.UTF_8).strip();
    }
}
