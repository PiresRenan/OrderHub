package io.github.piresrenan.orderhub.authorization.adapter.out.persistence.postgresql;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import io.github.piresrenan.orderhub.authorization.application.port.out.AuthorizationPersistenceException;
import io.github.piresrenan.orderhub.authorization.application.port.out.PlatformGrantLockRepository;
import io.github.piresrenan.orderhub.authorization.domain.model.PermissionCode;

/** Row locks on Platform grants; a row a concurrent transaction deleted is not returned once the lock is free. */
public final class PostgreSqlPlatformGrantLockRepository implements PlatformGrantLockRepository {

    private static final String ACTOR_SQL = """
            SELECT user_id, permission_code
            FROM access_control.administrative_grants
            WHERE scope_type = 'PLATFORM' AND user_id = ? AND permission_code IN ('PLATFORM_GRANTS_MANAGE', ?)
            ORDER BY user_id, permission_code
            FOR UPDATE
            """;

    private static final String REVOCATION_SQL = """
            SELECT user_id, permission_code
            FROM access_control.administrative_grants
            WHERE scope_type = 'PLATFORM'
              AND (permission_code = ? OR (user_id = ? AND permission_code = 'PLATFORM_GRANTS_MANAGE'))
            ORDER BY user_id, permission_code
            FOR UPDATE
            """;

    private final JdbcTemplate jdbc;

    /** Uses the shared JDBC boundary. */
    public PostgreSqlPlatformGrantLockRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
    }

    @Override
    public Set<PermissionCode> lockActorGrants(UUID actorUserId, PermissionCode permission) {
        return lock(ACTOR_SQL, actorUserId, permission.name()).stream().map(HeldGrant::permission)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public List<HeldGrant> lockForRevocation(UUID actorUserId, PermissionCode permission) {
        return lock(REVOCATION_SQL, permission.name(), actorUserId);
    }

    private List<HeldGrant> lock(String sql, Object first, Object second) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Platform grant locks require the caller transaction");
        }
        try {
            return jdbc.query(sql, (row, number) -> new HeldGrant(row.getObject("user_id", UUID.class),
                    PermissionCode.valueOf(row.getString("permission_code"))), first, second);
        } catch (DataAccessException exception) {
            throw new AuthorizationPersistenceException(exception);
        }
    }
}
