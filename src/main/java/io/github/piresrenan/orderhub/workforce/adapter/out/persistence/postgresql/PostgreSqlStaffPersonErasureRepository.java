package io.github.piresrenan.orderhub.workforce.adapter.out.persistence.postgresql;

import java.util.Objects;
import java.util.UUID;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.workforce.application.port.in.erasure.EraseStaffPersonDataUseCase;

/** PostgreSQL side of the erasure of a person in workforce (ADR-0033). */
public final class PostgreSqlStaffPersonErasureRepository implements EraseStaffPersonDataUseCase {

    private final JdbcTemplate jdbc;

    /** Takes the connection of the erasure transaction. */
    public PostgreSqlStaffPersonErasureRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public List<UUID> staffIdsOf(UUID userId) {
        return jdbc.queryForList("SELECT staff_id FROM workforce.staff_profiles WHERE user_id = ?", UUID.class, userId);
    }

    @Override
    public int eraseLabels(UUID userId) {
        int profiles = jdbc.update("UPDATE workforce.staff_profiles SET staff_label = NULL "
                + "WHERE user_id = ? AND staff_label IS NOT NULL", userId);
        int invitations = jdbc.update("""
                UPDATE workforce.staff_provisioning_intents SET staff_label = NULL
                WHERE staff_label IS NOT NULL AND intent_id IN (
                    SELECT intent_id FROM workforce.provisioning_events WHERE subject_user_id = ?)
                """, userId);
        return profiles + invitations;
    }
}
