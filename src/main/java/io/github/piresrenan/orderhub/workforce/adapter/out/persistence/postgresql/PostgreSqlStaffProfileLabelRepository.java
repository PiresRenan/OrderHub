package io.github.piresrenan.orderhub.workforce.adapter.out.persistence.postgresql;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.workforce.application.port.out.StaffProfileLabelRepository;

/** Reads and erases the labels of Staff profiles; it reads no other module's schema. */
public final class PostgreSqlStaffProfileLabelRepository implements StaffProfileLabelRepository {

    private static final LabelledProfile START = new LabelledProfile(new UUID(0, 0), new UUID(0, 0));

    private final JdbcTemplate jdbc;

    /** Uses the shared JDBC boundary. */
    public PostgreSqlStaffProfileLabelRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public List<LabelledProfile> findAfter(LabelledProfile after, int limit) {
        var position = after == null ? START : after;
        return jdbc.query("""
                SELECT tenant_id, user_id FROM workforce.staff_profiles
                WHERE staff_label IS NOT NULL AND (user_id, tenant_id) > (?, ?)
                ORDER BY user_id, tenant_id
                LIMIT ?
                """, (row, index) -> new LabelledProfile(row.getObject("tenant_id", UUID.class),
                        row.getObject("user_id", UUID.class)), position.userId(), position.tenantId(), limit);
    }

    @Override
    public int erase(UUID tenantId, Collection<UUID> userIds) {
        return jdbc.update("""
                UPDATE workforce.staff_profiles SET staff_label = NULL
                WHERE tenant_id = ? AND user_id IN (SELECT unnest(?)) AND staff_label IS NOT NULL
                """, statement -> {
                    statement.setObject(1, tenantId);
                    statement.setArray(2, statement.getConnection().createArrayOf("uuid", userIds.toArray()));
                });
    }
}
