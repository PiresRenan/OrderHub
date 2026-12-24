package io.github.piresrenan.orderhub.development;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.github.piresrenan.orderhub.workforce.application.port.in.PurgeExpiredStaffLabelsUseCase;
import io.micrometer.core.instrument.MeterRegistry;
import tools.jackson.databind.JsonNode;

/**
 * Why: the Staff label is personal data: it must be seen by the Tenant only, live only as long as it is needed
 * and never leak (ADR-0027).
 * Covers: issuance, replay, conflict, refusal of invalid values, consumption, suspension, termination,
 * cancellation, the first-Staff ceremony, the hourly purge and a sentinel over logs, meters, problems and evidence.
 * Prevents: a label that outlives the membership or the invitation, and one copied into logs or evidence.
 */
@ExtendWith(OutputCaptureExtension.class)
class SeededStaffLabelE2ETest {
    private static final String SENTINEL = "Zyxsentinel";
    private static final Map<String, String> PROPERTIES = Map.of("logging.level.org.springframework.web", "DEBUG");
    private static SeededE2E e2e;

    @BeforeAll
    static void start() throws Exception {
        PROPERTIES.forEach(System::setProperty);
        e2e = SeededE2E.start();
    }

    @AfterAll
    static void stop() {
        if (e2e != null) e2e.close();
        PROPERTIES.keySet().forEach(System::clearProperty);
    }

    @Test
    void theLabelLivesWithTheMembershipAndAppearsNowhereElse(CapturedOutput output) throws Exception {
        var alpha = e2e.tenant("alpha");
        var path = "/administration/tenants/" + alpha + "/staff-provisioning";
        var request = invitation(SENTINEL + " One");
        var issued = e2e.call("POST", path, "staff", null, request, 200);
        var intent = issued.get("intentId").asString();
        assertThat(e2e.call("POST", path, "staff", null, request, 200).get("intentId").asString()).isEqualTo(intent);

        var changed = new HashMap<>(request);
        changed.put("staffLabel", SENTINEL + " Other");
        assertThat(e2e.call("POST", path, "staff", null, changed, 409).toString()).doesNotContain(SENTINEL);
        for (var invalid : new Object[] {SENTINEL + "@example", " " + SENTINEL, SENTINEL + " 12345", "", Map.of("v", SENTINEL)}) {
            var bad = invitation(null);
            bad.put("staffLabel", invalid);
            var problem = e2e.call("POST", path, "staff", null, bad, 400);
            assertThat(problem.toString()).doesNotContain(SENTINEL);
        }
        assertThat(openItem(path, intent).get("staffLabel").asString()).isEqualTo(SENTINEL + " One");

        e2e.call("POST", "/identity/bootstrap/staff", "unbound", null, Map.of("credential", issued.get("credential").asString()), 200);
        assertThat(intentLabel(intent)).isNull();
        var staff = staffMember(alpha);
        assertThat(staff.get("staffLabel").asString()).isEqualTo(SENTINEL + " One");

        var membership = "/administration/tenants/" + alpha + "/memberships/" + staff.get("subjectId").asString();
        e2e.call("POST", membership + "/suspend", "staff", null, null, 200);
        assertThat(staffMember(alpha).get("staffLabel").asString()).isEqualTo(SENTINEL + " One");
        e2e.call("POST", membership + "/terminate", "staff", null, null, 200);
        assertThat(staffMember(alpha).get("staffLabel").isNull()).isTrue();
        assertThat(e2e.jdbc.queryForObject("SELECT count(*) FROM workforce.staff_profiles WHERE staff_label IS NOT NULL",
                Integer.class)).isZero();

        var cancelled = e2e.call("POST", path, "staff", null, invitation(SENTINEL + " Two"), 200).get("intentId").asString();
        e2e.call("DELETE", path + "/" + cancelled, "staff", null, null, 200);
        assertThat(intentLabel(cancelled)).isNull();

        LoggerFactory.getLogger(getClass()).info("capture-probe");
        assertThat(output.getAll()).contains("capture-probe").doesNotContain(SENTINEL);
        assertThat(e2e.bean(MeterRegistry.class).getMeters()).allSatisfy(
                meter -> assertThat(meter.getId().toString()).doesNotContain(SENTINEL));
        var tables = e2e.jdbc.queryForList("SELECT quote_ident(schemaname) || '.' || quote_ident(tablename) FROM pg_tables "
                + "WHERE schemaname NOT IN ('pg_catalog', 'information_schema')", String.class);
        for (var table : tables) {
            assertThat(e2e.jdbc.queryForObject("SELECT count(*) FROM " + table + " AS t WHERE t::text LIKE ?",
                    Integer.class, "%" + SENTINEL + "%")).as(table).isZero();
        }
    }

    @Test
    void theFirstStaffCeremonyTakesNoLabel() throws Exception {
        var request = new HashMap<String, Object>(SeededE2E.operation());
        request.put("staffLabel", "Platform chosen");
        e2e.call("POST", "/administration/tenants/" + e2e.tenant("epsilon") + "/initial-staff-provisioning", "platform", null,
                request, 400);
    }

    @Test
    void expiredInvitationsLoseTheLabelAndALockedOneDoesNotHoldTheOthers() throws Exception {
        var path = "/administration/tenants/" + e2e.tenant("alpha") + "/staff-provisioning";
        var held = e2e.call("POST", path, "staff", null, invitation("Held one"), 200).get("intentId").asString();
        var free = e2e.call("POST", path, "staff", null, invitation("Free one"), 200).get("intentId").asString();
        var recent = e2e.call("POST", path, "staff", null, invitation("Recent one"), 200).get("intentId").asString();
        try (var connection = e2e.jdbc.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("SELECT 1 FROM workforce.staff_provisioning_intents WHERE intent_id = '"
                        + UUID.fromString(held) + "' FOR UPDATE");
            }
            expire(free, "2 hours");
            expire(recent, "30 minutes");
            // The held row cannot be backdated while it is locked, so it is backdated in the holding transaction.
            try (var statement = connection.createStatement()) {
                statement.execute("UPDATE workforce.staff_provisioning_intents SET created_at = now() - interval '3 hours', "
                        + "expires_at = now() - interval '2 hours' WHERE intent_id = '" + UUID.fromString(held) + "'");
            }
            purge();
            assertThat(intentLabel(free)).isNull();
            assertThat(intentLabel(recent)).isEqualTo("Recent one");
            connection.commit();
        }
        purge();
        assertThat(intentLabel(held)).isNull();
        assertThat(intentLabel(recent)).isEqualTo("Recent one");
        e2e.call("DELETE", path + "/" + recent, "staff", null, null, 200);
    }

    private static void expire(String intent, String ago) {
        e2e.jdbc.update("UPDATE workforce.staff_provisioning_intents SET created_at = now() - interval '3 hours', "
                + "expires_at = now() - ?::interval WHERE intent_id = ?", ago, UUID.fromString(intent));
    }

    /** Bounded: a purge that waited for the held row would fail here instead of hanging. */
    private static void purge() throws Exception {
        CompletableFuture.runAsync(() -> e2e.bean(PurgeExpiredStaffLabelsUseCase.class).purgeOneBatch())
                .get(10, TimeUnit.SECONDS);
    }

    private static String intentLabel(String intent) {
        return e2e.jdbc.queryForObject("SELECT staff_label FROM workforce.staff_provisioning_intents WHERE intent_id = ?",
                String.class, UUID.fromString(intent));
    }

    private static JsonNode openItem(String path, String intent) throws Exception {
        return SeededE2E.find(e2e.call("GET", path + "?limit=100", "staff", null, null, 200).get("items"), "intentId", intent);
    }

    private static JsonNode staffMember(String tenant) throws Exception {
        return SeededE2E.find(e2e.call("GET", "/administration/tenants/" + tenant + "/staff?limit=100", "staff", null, null, 200)
                .get("items"), "subjectId", e2e.userOf("unbound"));
    }

    private static HashMap<String, Object> invitation(String label) {
        var request = new HashMap<String, Object>(SeededE2E.operation());
        request.put("departmentId", e2e.placement("alpha").get("departmentId").asString());
        request.put("positionId", e2e.placement("alpha").get("positionId").asString());
        if (label != null) {
            request.put("staffLabel", label);
        }
        return request;
    }
}
