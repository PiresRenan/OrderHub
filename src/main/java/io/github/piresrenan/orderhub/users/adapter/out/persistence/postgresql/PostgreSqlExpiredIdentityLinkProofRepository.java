package io.github.piresrenan.orderhub.users.adapter.out.persistence.postgresql;

import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.users.application.port.out.ExpiredIdentityLinkProofRepository;

/** Deletes identity link proofs thirty days after they expired (proposed term, ADR-0033). */
public final class PostgreSqlExpiredIdentityLinkProofRepository implements ExpiredIdentityLinkProofRepository {

    private final JdbcTemplate jdbc;

    /** Takes the connection the purge runs on. */
    public PostgreSqlExpiredIdentityLinkProofRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public int deleteBatch(int limit) {
        return jdbc.update("""
                DELETE FROM users.external_identity_link_proofs
                WHERE proof_id = ANY (ARRAY(
                    SELECT proof_id FROM users.external_identity_link_proofs
                    WHERE expires_at < now() - interval '30 days'
                    ORDER BY expires_at
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED))
                """, limit);
    }
}
