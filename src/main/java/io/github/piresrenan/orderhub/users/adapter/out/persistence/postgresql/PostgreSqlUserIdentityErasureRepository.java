package io.github.piresrenan.orderhub.users.adapter.out.persistence.postgresql;

import java.util.Objects;
import java.util.UUID;
import java.time.OffsetDateTime;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.users.application.port.in.erasure.EraseUserIdentityUseCase;

/** PostgreSQL side of the erasure of a person in users (ADR-0033). */
public final class PostgreSqlUserIdentityErasureRepository implements EraseUserIdentityUseCase {

    private final JdbcTemplate jdbc;

    /** Takes the connection of the erasure transaction. */
    public PostgreSqlUserIdentityErasureRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public Optional<UUID> findUser(String issuer, String subject) {
        return jdbc.queryForList("SELECT user_id FROM users.external_identity_bindings WHERE issuer = ? AND subject = ?",
                UUID.class, issuer, subject).stream().findFirst();
    }

    @Override
    public boolean lockUser(UUID userId) {
        jdbc.execute("LOCK TABLE users.tenant_memberships IN SHARE MODE");
        return !jdbc.queryForList("SELECT id FROM users.users WHERE id = ? FOR UPDATE", UUID.class, userId).isEmpty();
    }

    @Override
    public boolean hasMembershipNotEnded(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users.tenant_memberships "
                + "WHERE user_id = ? AND status <> 'TERMINATED')", Boolean.class, userId));
    }

    @Override
    public Erasure erase(UUID userId) {
        int identities = jdbc.update("""
                UPDATE users.external_identity_bindings
                SET issuer = 'urn:orderhub:erased', subject = binding_id::text, active = FALSE
                WHERE user_id = ? AND issuer <> 'urn:orderhub:erased'
                """, userId);
        int proofs = jdbc.update("""
                UPDATE users.external_identity_link_proofs SET cancelled_at = clock_timestamp()
                WHERE user_id = ? AND consumed_at IS NULL AND cancelled_at IS NULL
                """, userId);
        jdbc.update("""
                INSERT INTO users.person_erasure_events (event_id, user_id, action, correlation_id)
                VALUES (gen_random_uuid(), ?, 'ERASED', gen_random_uuid())
                ON CONFLICT (user_id) DO NOTHING
                """, userId);
        var erasedAt = jdbc.queryForObject("SELECT occurred_at FROM users.person_erasure_events WHERE user_id = ?",
                OffsetDateTime.class, userId);
        return new Erasure(erasedAt.toInstant(), identities, proofs);
    }
}
