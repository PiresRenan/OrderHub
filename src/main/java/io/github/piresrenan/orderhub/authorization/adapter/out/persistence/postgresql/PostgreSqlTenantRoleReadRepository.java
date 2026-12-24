package io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

import io.github.piresrenan.orderhub.authorization.application.port.out.AuthorizationPersistenceException;
import io.github.piresrenan.orderhub.authorization.application.port.out.TenantRoleReadRepository;

/** Tenant role reads through the assignment and role keys, one statement each. */
public final class PostgreSqlTenantRoleReadRepository implements TenantRoleReadRepository {

    private static final String ROLE_CODES_SQL = """
            SELECT assignment.user_id, role.code
            FROM access_control.role_assignments assignment
            JOIN access_control.role_definitions role
              ON role.role_id = assignment.role_id AND role.tenant_id = assignment.tenant_id
            WHERE assignment.tenant_id = ?
              AND assignment.user_id IN (SELECT unnest(?))
            ORDER BY assignment.user_id, role.code
            """;

    private static final String ROLES_FIRST_SQL = """
            SELECT code, authority_band, mutability FROM (
                (SELECT code, authority_band, mutability
                 FROM access_control.role_definitions
                 WHERE tenant_id = ?
                 ORDER BY code
                 LIMIT ?)
                UNION ALL
                (SELECT code, authority_band, mutability
                 FROM access_control.role_definitions
                 WHERE tenant_id IS NULL AND mutability <> 'SYSTEM_LOCKED'
                 ORDER BY code
                 LIMIT ?)
            ) roles
            ORDER BY code
            LIMIT ?
            """;

    private static final String ROLES_NEXT_SQL = """
            SELECT code, authority_band, mutability FROM (
                (SELECT code, authority_band, mutability
                 FROM access_control.role_definitions
                 WHERE tenant_id = ? AND code > ?
                 ORDER BY code
                 LIMIT ?)
                UNION ALL
                (SELECT code, authority_band, mutability
                 FROM access_control.role_definitions
                 WHERE tenant_id IS NULL AND mutability <> 'SYSTEM_LOCKED' AND code > ?
                 ORDER BY code
                 LIMIT ?)
            ) roles
            ORDER BY code
            LIMIT ?
            """;

    private static final RowMapper<RoleRow> ROLE = (resultSet, rowNumber) -> new RoleRow(
            resultSet.getString("code"), resultSet.getString("authority_band"), resultSet.getString("mutability"));

    private final JdbcTemplate jdbcTemplate;

    /** Uses the shared JDBC boundary. */
    public PostgreSqlTenantRoleReadRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public Map<UUID, List<String>> roleCodes(UUID tenantId, Collection<UUID> userIds) {
        try {
            var codes = new HashMap<UUID, List<String>>();
            jdbcTemplate.query(ROLE_CODES_SQL,
                    statement -> {
                        statement.setObject(1, tenantId);
                        statement.setArray(2, statement.getConnection().createArrayOf("uuid", userIds.toArray()));
                    },
                    (RowCallbackHandler) resultSet -> codes.computeIfAbsent(
                            resultSet.getObject("user_id", UUID.class), user -> new ArrayList<>())
                            .add(resultSet.getString("code")));
            return codes;
        } catch (DataAccessException exception) {
            throw new AuthorizationPersistenceException(exception);
        }
    }

    @Override
    public List<RoleRow> roles(UUID tenantId, String afterCode, int limit) {
        try {
            return afterCode == null
                    ? jdbcTemplate.query(ROLES_FIRST_SQL, ROLE, tenantId, limit, limit, limit)
                    : jdbcTemplate.query(ROLES_NEXT_SQL, ROLE, tenantId, afterCode, limit, afterCode, limit, limit);
        } catch (DataAccessException exception) {
            throw new AuthorizationPersistenceException(exception);
        }
    }
}
