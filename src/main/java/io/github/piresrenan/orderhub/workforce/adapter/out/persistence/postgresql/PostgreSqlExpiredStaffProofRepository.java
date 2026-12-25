package io.github.piresrenan.orderhub.workforce.adapter.out.persistence.postgresql;

import java.util.Objects;

import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.workforce.application.port.out.ExpiredStaffProofRepository;

/** Deletes Staff provisioning proofs thirty days after they expired (proposed term, ADR-0033). */
public final class PostgreSqlExpiredStaffProofRepository implements ExpiredStaffProofRepository {

    private final JdbcTemplate jdbc;

    /** Takes the connection the purge runs on. */
    public PostgreSqlExpiredStaffProofRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public int deleteBatch(int limit) {
        return jdbc.update("""
                DELETE FROM workforce.staff_provisioning_intents
                WHERE intent_id = ANY (ARRAY(
                    SELECT intent_id FROM workforce.staff_provisioning_intents
                    WHERE expires_at < now() - interval '30 days'
                    ORDER BY expires_at
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED))
                """, limit);
    }
}
