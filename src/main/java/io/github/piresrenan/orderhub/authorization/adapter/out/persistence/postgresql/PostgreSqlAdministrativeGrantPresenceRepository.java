package io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql;

import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.authorization.application.port.in.erasure.HoldsAdministrativeGrantUseCase;

/** PostgreSQL side of the erasure of a person in authorization (ADR-0033). */
public final class PostgreSqlAdministrativeGrantPresenceRepository implements HoldsAdministrativeGrantUseCase {

    private final JdbcTemplate jdbc;

    /** Takes the connection of the erasure transaction. */
    public PostgreSqlAdministrativeGrantPresenceRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public boolean holdsAnyGrant(UUID userId) {
        jdbc.execute("LOCK TABLE access_control.administrative_grants IN SHARE MODE");
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM access_control.administrative_grants "
                + "WHERE user_id = ?)", Boolean.class, userId));
    }
}
