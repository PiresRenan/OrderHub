package io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.authorization.application.port.out.AdministrativeGrantReadRepository;
import io.github.piresrenan.orderhub.authorization.application.port.out.AuthorizationPersistenceException;

/** Grant reads through the unique grant identity and the scope index, one statement each. */
public final class PostgreSqlAdministrativeGrantReadRepository implements AdministrativeGrantReadRepository {

    private static final String CAPABILITIES_SQL = """
            SELECT permission_code, false AS organization
            FROM access_control.administrative_grants
            WHERE user_id = ? AND scope_type = 'PLATFORM'
            UNION ALL
            SELECT NULL, true
            WHERE EXISTS (
                SELECT 1
                FROM access_control.administrative_grants
                WHERE user_id = ? AND scope_type = 'ORGANIZATION')
            """;

    private static final String HOLDERS_FIRST_SQL = """
            SELECT user_id, array_agg(permission_code ORDER BY permission_code) AS permission_codes
            FROM access_control.administrative_grants
            WHERE scope_type = 'ORGANIZATION' AND scope_id = ?
            GROUP BY user_id
            ORDER BY user_id
            LIMIT ?
            """;

    private static final String HOLDERS_NEXT_SQL = """
            SELECT user_id, array_agg(permission_code ORDER BY permission_code) AS permission_codes
            FROM access_control.administrative_grants
            WHERE scope_type = 'ORGANIZATION' AND scope_id = ? AND user_id > ?
            GROUP BY user_id
            ORDER BY user_id
            LIMIT ?
            """;

    private static final String PLATFORM_FIRST_SQL = """
            SELECT user_id, array_agg(permission_code ORDER BY permission_code COLLATE "C") AS permission_codes
            FROM access_control.administrative_grants
            WHERE scope_type = 'PLATFORM'
            GROUP BY user_id
            ORDER BY user_id
            LIMIT ?
            """;

    private static final String PLATFORM_NEXT_SQL = """
            SELECT user_id, array_agg(permission_code ORDER BY permission_code COLLATE "C") AS permission_codes
            FROM access_control.administrative_grants
            WHERE scope_type = 'PLATFORM' AND user_id > ?
            GROUP BY user_id
            ORDER BY user_id
            LIMIT ?
            """;

    private static final String ORGANIZATIONS_FIRST_SQL = """
            SELECT scope_id
            FROM access_control.administrative_grants
            WHERE user_id = ? AND scope_type = 'ORGANIZATION'
            GROUP BY scope_id
            ORDER BY scope_id
            LIMIT ?
            """;

    private static final String ORGANIZATIONS_NEXT_SQL = """
            SELECT scope_id
            FROM access_control.administrative_grants
            WHERE user_id = ? AND scope_type = 'ORGANIZATION' AND scope_id > ?
            GROUP BY scope_id
            ORDER BY scope_id
            LIMIT ?
            """;

    private final JdbcTemplate jdbcTemplate;

    /** Uses the shared JDBC boundary. */
    public PostgreSqlAdministrativeGrantReadRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public CapabilitiesRow capabilities(UUID userId) {
        try {
            var rows = jdbcTemplate.query(CAPABILITIES_SQL,
                    (resultSet, rowNumber) -> new Object[] {resultSet.getString(1), resultSet.getBoolean(2)},
                    userId, userId);
            var permissions = rows.stream().filter(row -> !(Boolean) row[1]).map(row -> (String) row[0]).sorted().toList();
            return new CapabilitiesRow(permissions, rows.stream().anyMatch(row -> (Boolean) row[1]));
        } catch (DataAccessException exception) {
            throw new AuthorizationPersistenceException(exception);
        }
    }

    @Override
    public List<HolderRow> holders(UUID organizationId, UUID afterUserId, int limit) {
        try {
            org.springframework.jdbc.core.RowMapper<HolderRow> mapper = (resultSet, rowNumber) -> new HolderRow(
                    resultSet.getObject("user_id", UUID.class), codes(resultSet.getArray("permission_codes")));
            return afterUserId == null
                    ? jdbcTemplate.query(HOLDERS_FIRST_SQL, mapper, organizationId, limit)
                    : jdbcTemplate.query(HOLDERS_NEXT_SQL, mapper, organizationId, afterUserId, limit);
        } catch (DataAccessException exception) {
            throw new AuthorizationPersistenceException(exception);
        }
    }

    @Override
    public List<HolderRow> platformHolders(UUID afterUserId, int limit) {
        try {
            org.springframework.jdbc.core.RowMapper<HolderRow> mapper = (resultSet, rowNumber) -> new HolderRow(
                    resultSet.getObject("user_id", UUID.class), codes(resultSet.getArray("permission_codes")));
            return afterUserId == null
                    ? jdbcTemplate.query(PLATFORM_FIRST_SQL, mapper, limit)
                    : jdbcTemplate.query(PLATFORM_NEXT_SQL, mapper, afterUserId, limit);
        } catch (DataAccessException exception) {
            throw new AuthorizationPersistenceException(exception);
        }
    }

    @Override
    public List<UUID> organizationIds(UUID userId, UUID afterId, int limit) {
        try {
            org.springframework.jdbc.core.RowMapper<UUID> mapper = (resultSet, rowNumber) -> resultSet.getObject(1, UUID.class);
            return afterId == null
                    ? jdbcTemplate.query(ORGANIZATIONS_FIRST_SQL, mapper, userId, limit)
                    : jdbcTemplate.query(ORGANIZATIONS_NEXT_SQL, mapper, userId, afterId, limit);
        } catch (DataAccessException exception) {
            throw new AuthorizationPersistenceException(exception);
        }
    }

    private static List<String> codes(java.sql.Array array) throws SQLException {
        return Arrays.stream((Object[]) array.getArray()).map(String.class::cast).toList();
    }
}
