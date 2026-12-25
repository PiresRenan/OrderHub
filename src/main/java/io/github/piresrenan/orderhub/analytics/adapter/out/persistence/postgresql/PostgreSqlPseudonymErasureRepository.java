package io.github.piresrenan.orderhub.analytics.adapter.out.persistence.postgresql;

import java.util.Objects;
import java.util.UUID;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.analytics.application.port.in.erasure.EraseAnalyticalPseudonymsUseCase;

/** PostgreSQL side of the erasure of a person in analytics (ADR-0033). */
public final class PostgreSqlPseudonymErasureRepository implements EraseAnalyticalPseudonymsUseCase {

    private final JdbcTemplate jdbc;

    /** Takes the connection of the erasure transaction. */
    public PostgreSqlPseudonymErasureRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public int erasePseudonyms(List<UUID> operationalSubjectIds) {
        int removed = 0;
        for (var subject : operationalSubjectIds) {
            removed += jdbc.update("DELETE FROM analytics.subject_pseudonyms WHERE operational_subject_id = ?", subject);
        }
        return removed;
    }
}
