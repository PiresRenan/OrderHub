package io.github.piresrenan.orderhub.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Why: the digests move from 32 to 48 bytes (SHA-384) while the previous version keeps writing 32 during a rollout,
 * and the swap must not lock a large table or change a row (#68, OH-034).
 * Scenario: a V47 database with one 32-byte row in each of the five tables that hold digests (the ceremony
 * singleton has its own test), migrated to V48 and then V49.
 * Covers: the eight constraints exist as NOT VALID after V48 and validated after V49; no row changes; an old row
 * can still be updated; new rows accept 32 and 48 bytes (64 or 96 hex characters, tied to the fingerprint version)
 * and refuse any other length, already while the constraint is NOT VALID.
 * Prevents: a migration that rewrites rows, validates inside the lock of the swap, or leaves a length unprotected.
 */
@Testcontainers
class Sha384DigestMigrationTest {
    private static final String HISTORY = "classpath:db/migration";
    private static final String BASELINE = "classpath:db/baseline";

    private static final List<String> CONSTRAINTS = List.of(
            "ck_customer_link_proof_digest", "ck_external_identity_link_digest",
            "ck_workforce_provisioning_intent_secret_digest_length", "ck_workforce_provisioning_intent_fingerprint_length",
            "ck_order_request_idempotency_key_digest_length", "ck_order_request_idempotency_request_fingerprint_length",
            "ck_inventory_movement_fingerprint", "ck_bootstrap_first_operator_ceremony_fingerprint");

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("postgres:18.6-trixie@sha256:"
                    + "4ef4dbc939d61acea57712655ddb4b4ab27419c913f94cca0cd57cb3ea3c2280")
                    .asCompatibleSubstituteFor("postgres"));

    @Test
    void theSwapIsNotValidFirstThenValidatedAndNoRowChanges() throws SQLException {
        var admin = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        new JdbcTemplate(admin).execute("CREATE DATABASE sha384_swap");
        var url = POSTGRES.getJdbcUrl().replaceFirst("/[^/?]+(\\?.*)?$", "/sha384_swap");
        var source = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        migrate(source, "47");

        try (var single = new SingleConnectionDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword(), true)) {
            var jdbc = new JdbcTemplate(single);
            // The owner skips foreign keys and row triggers for the fixtures only; check constraints still apply.
            jdbc.execute("SET session_replication_role = replica");
            insertOldRows(jdbc);
            var before = rows(jdbc);

            migrate(source, "48");
            assertThat(validated(jdbc)).as("after V48 every swapped constraint is NOT VALID").containsOnly(false);
            assertThat(rows(jdbc)).as("V48 changes no row").isEqualTo(before);
            assertEnforcedOnNewRows(jdbc);
            var beforeValidation = rows(jdbc);

            migrate(source, "49");
            assertThat(validated(jdbc)).as("after V49 every swapped constraint is validated").containsOnly(true);
            assertThat(rows(jdbc)).as("V49 changes no row").isEqualTo(beforeValidation);
            assertEnforcedOnNewRows(jdbc);
            assertOldRowsStillUpdatable(jdbc);
        }
        Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false")).dataSource(source).locations(HISTORY, BASELINE).target("49").load().validate();
    }

    private static void migrate(DriverManagerDataSource source, String target) {
        Flyway.configure().configuration(java.util.Map.of("flyway.postgresql.transactional.lock", "false")).dataSource(source).locations(HISTORY, BASELINE).target(target).load().migrate();
    }

    private static List<Boolean> validated(JdbcTemplate jdbc) {
        var names = String.join(",", CONSTRAINTS.stream().map(name -> "'" + name + "'").toList());
        var result = jdbc.queryForList("SELECT convalidated FROM pg_constraint WHERE conname IN (" + names
                + ") ORDER BY conname", Boolean.class);
        assertThat(result).hasSize(CONSTRAINTS.size());
        return result;
    }

    /** Every row as text, so byte arrays compare by content. */
    private static List<List<String>> rows(JdbcTemplate jdbc) {
        return List.of("customers.account_link_proofs", "users.external_identity_link_proofs",
                "workforce.staff_provisioning_intents", "orders.order_request_idempotency", "inventory.movements").stream()
                .map(table -> jdbc.queryForList("SELECT t::text FROM " + table + " t ORDER BY 1", String.class)).toList();
    }

    private static void insertOldRows(JdbcTemplate jdbc) {
        var old = new byte[32];
        old[0] = 1;
        jdbc.update("""
                INSERT INTO customers.account_link_proofs (proof_id, tenant_id, customer_id, issued_by_user_id, operation_id,
                    correlation_id, credential_digest, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, now(), now() + interval '15 minutes')
                """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), old);
        jdbc.update("""
                INSERT INTO users.external_identity_link_proofs (proof_id, user_id, operation_id, correlation_id,
                    credential_digest, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, now(), now() + interval '15 minutes')
                """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), old);
        jdbc.update("""
                INSERT INTO workforce.staff_provisioning_intents (intent_id, tenant_id, secret_digest, issued_by_user_id,
                    department_id, position_id, operation_id, request_fingerprint, expires_at, correlation_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, now() + interval '30 minutes', ?, now())
                """, UUID.randomUUID(), UUID.randomUUID(), old, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), old, UUID.randomUUID());
        jdbc.update("""
                INSERT INTO orders.order_request_idempotency (tenant_id, operation, key_digest, request_fingerprint, state,
                    created_at)
                VALUES (?, 'CREATE_ORDER_V1', ?, ?, 'PROCESSING', now())
                """, UUID.randomUUID(), old, old);
        jdbc.update("""
                INSERT INTO inventory.movements (tenant_id, operation_id, actor_user_id, variant_id, movement_type, delta,
                    reason, correlation_id, occurred_at, fingerprint_version, fingerprint)
                VALUES (?, ?, ?, ?, 'RECEIPT', 5, 'DELIVERY', ?, now(), 1, ?)
                """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "ab".repeat(32));
    }

    /** New rows of 32 and 48 bytes pass; any other length fails with a check violation. */
    private static void assertEnforcedOnNewRows(JdbcTemplate jdbc) {
        for (var length : new int[] {31, 33, 47, 49, 64}) {
            var digest = new byte[length];
            assertThatThrownBy(() -> insertProof(jdbc, digest)).as("%d bytes", length)
                    .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("ck_customer_link_proof_digest");
            assertThatThrownBy(() -> insertIdempotency(jdbc, digest, new byte[32])).as("key %d bytes", length)
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> insertIdempotency(jdbc, new byte[32], digest)).as("fingerprint %d bytes", length)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        for (var length : new int[] {32, 48}) {
            insertProof(jdbc, unique(length));
            insertIdempotency(jdbc, unique(length), unique(length));
        }
        insertMovement(jdbc, 1, "cd".repeat(32));
        insertMovement(jdbc, 2, "ef".repeat(48));
        assertThatThrownBy(() -> insertMovement(jdbc, 2, "ef".repeat(32))).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertMovement(jdbc, 1, "ef".repeat(48))).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertMovement(jdbc, 3, "ef".repeat(48))).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertMovement(jdbc, 2, "EF".repeat(48))).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insertMovement(jdbc, 2, "ef".repeat(40))).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static void assertOldRowsStillUpdatable(JdbcTemplate jdbc) {
        assertThat(jdbc.update("UPDATE customers.account_link_proofs SET consumed_at = created_at + interval '1 minute' "
                + "WHERE octet_length(credential_digest) = 32 AND consumed_at IS NULL AND cancelled_at IS NULL")).isPositive();
        assertThat(jdbc.update("UPDATE users.external_identity_link_proofs SET consumed_at = created_at + interval '1 minute' "
                + "WHERE octet_length(credential_digest) = 32")).isPositive();
        assertThat(jdbc.update("UPDATE workforce.staff_provisioning_intents SET consumed_at = created_at + interval '1 minute' "
                + "WHERE octet_length(secret_digest) = 32")).isPositive();
        assertThat(jdbc.update("UPDATE orders.order_request_idempotency SET state = 'COMPLETED', order_id = gen_random_uuid(), "
                + "order_status = 'CREATED', allocation_outcome = 'FULLY_ALLOCATED', completed_at = now() "
                + "WHERE octet_length(key_digest) = 32 AND state = 'PROCESSING'")).isPositive();
        assertThat(jdbc.update("UPDATE inventory.movements SET reason = 'RECOUNT' WHERE fingerprint_version = 1")).isPositive();
    }

    @Test
    void theCeremonyFingerprintAcceptsOnlyTheTwoHexLengths() throws SQLException {
        var admin = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        new JdbcTemplate(admin).execute("CREATE DATABASE sha384_ceremony");
        var url = POSTGRES.getJdbcUrl().replaceFirst("/[^/?]+(\\?.*)?$", "/sha384_ceremony");
        var source = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        migrate(source, "49");
        var jdbc = new JdbcTemplate(source);
        var complete = """
                UPDATE bootstrap.first_operator_ceremony SET state = 'COMPLETED', operation_id = ?, operator_user_id = ?,
                    request_fingerprint = ?, completed_at = now()
                """;
        for (var invalid : List.of("ab".repeat(31), "ab".repeat(40), "AB".repeat(48), "zz".repeat(32), "ab".repeat(33))) {
            assertThatThrownBy(() -> jdbc.update(complete, UUID.randomUUID(), UUID.randomUUID(), invalid))
                    .as(invalid).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThat(jdbc.queryForObject("SELECT state FROM bootstrap.first_operator_ceremony", String.class)).isEqualTo("OPEN");
        assertThat(jdbc.update(complete, UUID.randomUUID(), UUID.randomUUID(), "ab".repeat(48))).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT state, length(request_fingerprint) AS n FROM bootstrap.first_operator_ceremony"))
                .containsExactly(Map.of("state", "COMPLETED", "n", 96));
    }

    /** Random bytes, because the credential digest and the idempotency key are unique. */
    private static byte[] unique(int length) {
        var bytes = new byte[length];
        new java.security.SecureRandom().nextBytes(bytes);
        return bytes;
    }

    private static void insertProof(JdbcTemplate jdbc, byte[] digest) {
        jdbc.update("""
                INSERT INTO customers.account_link_proofs (proof_id, tenant_id, customer_id, issued_by_user_id, operation_id,
                    correlation_id, credential_digest, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, now(), now() + interval '15 minutes')
                """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), digest);
    }

    private static void insertIdempotency(JdbcTemplate jdbc, byte[] key, byte[] fingerprint) {
        jdbc.update("""
                INSERT INTO orders.order_request_idempotency (tenant_id, operation, key_digest, request_fingerprint, state,
                    created_at)
                VALUES (?, 'CREATE_ORDER_V1', ?, ?, 'PROCESSING', now())
                """, UUID.randomUUID(), key, fingerprint);
    }

    private static void insertMovement(JdbcTemplate jdbc, int version, String fingerprint) {
        jdbc.update("""
                INSERT INTO inventory.movements (tenant_id, operation_id, actor_user_id, variant_id, movement_type, delta,
                    reason, correlation_id, occurred_at, fingerprint_version, fingerprint)
                VALUES (?, ?, ?, ?, 'RECEIPT', 5, 'DELIVERY', ?, now(), ?, ?)
                """, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                version, fingerprint);
    }
}
