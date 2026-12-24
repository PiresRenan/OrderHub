package io.github.piresrenan.orderhub.users.adapter.out.persistence.postgresql;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import io.github.piresrenan.orderhub.users.application.port.out.TenantMembershipPersistenceException;
import io.github.piresrenan.orderhub.users.application.port.out.TenantMembershipStatusRepository;

/** Reads the statuses of one page of Users through UNIQUE (tenant_id, user_id), in one statement. */
public final class PostgreSqlTenantMembershipStatusRepository implements TenantMembershipStatusRepository {

    private static final String STATUSES_SQL = """
            SELECT user_id, status
            FROM users.tenant_memberships
            WHERE tenant_id = ?
              AND user_id IN (SELECT unnest(?))
            """;

    private final JdbcTemplate jdbcTemplate;

    /** Uses the shared JDBC boundary. */
    public PostgreSqlTenantMembershipStatusRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Map<UUID, String> findStatuses(UUID tenantId, Collection<UUID> userIds) {
        try {
            var statuses = new HashMap<UUID, String>();
            jdbcTemplate.query(STATUSES_SQL,
                    statement -> {
                        statement.setObject(1, tenantId);
                        statement.setArray(2, statement.getConnection().createArrayOf("uuid", userIds.toArray()));
                    },
                    (RowCallbackHandler) resultSet -> statuses.put(
                            resultSet.getObject("user_id", UUID.class), resultSet.getString("status")));
            return statuses;
        } catch (DataAccessException exception) {
            throw new TenantMembershipPersistenceException(exception);
        }
    }
}
