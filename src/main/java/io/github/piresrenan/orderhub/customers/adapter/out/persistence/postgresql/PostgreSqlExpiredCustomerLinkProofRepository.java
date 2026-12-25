package io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql;

import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.customers.application.port.out.ExpiredCustomerLinkProofRepository;

/** Deletes Customer account link proofs thirty days after they expired (proposed term, ADR-0033). */
public final class PostgreSqlExpiredCustomerLinkProofRepository implements ExpiredCustomerLinkProofRepository {

    private final JdbcTemplate jdbc;

    /** Takes the connection the purge runs on. */
    public PostgreSqlExpiredCustomerLinkProofRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public int deleteBatch(int limit) {
        return jdbc.update("""
                DELETE FROM customers.account_link_proofs
                WHERE proof_id = ANY (ARRAY(
                    SELECT proof_id FROM customers.account_link_proofs
                    WHERE expires_at < now() - interval '30 days'
                    ORDER BY expires_at
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED))
                """, limit);
    }
}
