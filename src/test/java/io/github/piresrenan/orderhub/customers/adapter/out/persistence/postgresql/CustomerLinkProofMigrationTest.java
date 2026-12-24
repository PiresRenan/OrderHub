package io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql;

import static org.assertj.core.api.Assertions.assertThat;
import io.github.piresrenan.orderhub.support.ConstraintViolations;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import io.github.piresrenan.orderhub.support.PostgreSqlTestConfiguration;

/** Customer proof durability is independent of Staff placement and role state. */
/**
 * Why: Customer identity and ownership must remain separate from Staff and arbitrary selectors.
 * Covers: Customer schema, exact ownership and linking behavior exercised by this suite.
 * Prevents: Account takeover, cross-Tenant ownership and regressions hidden by invalid cleanup fixtures.
 */
@SpringBootTest
@Import(PostgreSqlTestConfiguration.class)
@TestPropertySource(properties = {"orderhub.security.jwt.token-profile=GENERIC", "orderhub.security.jwt.algorithms=RS256"})
class CustomerLinkProofMigrationTest {
    @Autowired private JdbcTemplate jdbc;

    @Test void proofRequiresAnExistingCustomerInTheSameTenant() {
        var tenant = UUID.randomUUID();
        var customer = UUID.randomUUID();
        jdbc.update("INSERT INTO customers.customer_profiles VALUES (?, ?)", tenant, customer);
        ConstraintViolations.assertViolates("fk_customer_link_proof_profile", () -> insert(UUID.randomUUID(), customer, new byte[32], "15 minutes"));
        insert(tenant, customer, new byte[32], "15 minutes");
    }

    @Test void databaseBoundsDigestAndLifetime() {
        var tenant = UUID.randomUUID();
        var customer = UUID.randomUUID();
        jdbc.update("INSERT INTO customers.customer_profiles VALUES (?, ?)", tenant, customer);
        ConstraintViolations.assertViolates("ck_customer_link_proof_digest", () -> insert(tenant, customer, new byte[31], "15 minutes"));
        ConstraintViolations.assertViolates("ck_customer_link_proof_lifetime", () -> insert(tenant, customer, new byte[32], "25 hours"));
        ConstraintViolations.assertViolates("ck_customer_link_proof_lifetime", () -> insert(tenant, customer, new byte[32], "-1 second"));
    }

    @Test void schemaContainsNoRawCredentialOrContactSelectors() {
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = 'customers' AND table_name = 'account_link_proofs'
                ORDER BY ordinal_position
                """, String.class)).containsExactly("proof_id", "tenant_id", "customer_id", "issued_by_user_id",
                        "operation_id", "correlation_id", "credential_digest", "created_at", "expires_at", "consumed_at", "cancelled_at");
    }

    @Test void evidenceIsAppendOnlyAndContainsOnlyInternalAttribution() {
        var event = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO customers.account_link_events
                  (event_id, tenant_id, customer_id, proof_id, actor_user_id, action, correlation_id)
                VALUES (?, ?, ?, ?, ?, 'ISSUED', ?)
                """, event, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        ConstraintViolations.assertViolates("ck_customer_link_event_append_only", () -> jdbc.update("UPDATE customers.account_link_events SET action = 'CANCELLED' WHERE event_id = ?", event));
        ConstraintViolations.assertViolates("ck_customer_link_event_append_only", () -> jdbc.update("DELETE FROM customers.account_link_events WHERE event_id = ?", event));
        ConstraintViolations.assertViolates("ck_customer_link_event_append_only", () -> jdbc.execute("TRUNCATE customers.account_link_events"));
        assertThat(jdbc.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = 'customers' AND table_name = 'account_link_events' ORDER BY ordinal_position
                """, String.class)).containsExactly("event_id", "tenant_id", "customer_id", "proof_id", "actor_user_id",
                        "subject_user_id", "action", "correlation_id", "occurred_at");
    }

    private void insert(UUID tenant, UUID customer, byte[] digest, String lifetime) {
        jdbc.update("""
                INSERT INTO customers.account_link_proofs
                  (proof_id, tenant_id, customer_id, issued_by_user_id, operation_id, correlation_id,
                   credential_digest, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, statement_timestamp(), statement_timestamp() + CAST(? AS interval))
                """, UUID.randomUUID(), tenant, customer, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), digest, lifetime);
    }
}
