package io.github.piresrenan.orderhub.tenants.adapter.out.persistence.postgresql;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import io.github.piresrenan.orderhub.tenants.application.port.out.TenantDirectoryRepository;
import io.github.piresrenan.orderhub.tenants.application.port.out.TenantPersistenceException;
import io.github.piresrenan.orderhub.tenants.domain.model.Tenant;
import io.github.piresrenan.orderhub.tenants.domain.model.TenantStatus;

/** Keyset scan, point read and conflict-free insert of Tenants through explicit SQL. */
public final class PostgreSqlTenantDirectoryRepository implements TenantDirectoryRepository {

    private static final String FIRST_PAGE_SQL = """
            SELECT id, name, status
            FROM tenants.tenants
            ORDER BY id
            LIMIT ?
            """;

    private static final String NEXT_PAGE_SQL = """
            SELECT id, name, status
            FROM tenants.tenants
            WHERE id > ?
            ORDER BY id
            LIMIT ?
            """;

    private static final String FIND_SQL = """
            SELECT id, name, status
            FROM tenants.tenants
            WHERE id = ?
            """;

    private static final String INSERT_IF_ABSENT_SQL = """
            INSERT INTO tenants.tenants (id, name, status)
            VALUES (?, ?, ?)
            ON CONFLICT (id) DO NOTHING
            RETURNING id
            """;

    private static final RowMapper<Tenant> TENANT = (resultSet, rowNumber) -> Tenant.rehydrate(
            resultSet.getObject("id", UUID.class),
            resultSet.getString("name"),
            TenantStatus.valueOf(resultSet.getString("status")));

    private final JdbcTemplate jdbcTemplate;

    /** Uses the shared JDBC boundary. */
    public PostgreSqlTenantDirectoryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Tenant> findPage(UUID afterId, int limit) {
        try {
            return afterId == null
                    ? jdbcTemplate.query(FIRST_PAGE_SQL, TENANT, limit)
                    : jdbcTemplate.query(NEXT_PAGE_SQL, TENANT, afterId, limit);
        } catch (DataAccessException exception) {
            throw new TenantPersistenceException(exception);
        }
    }

    @Override
    public Optional<Tenant> find(UUID tenantId) {
        try {
            return jdbcTemplate.query(FIND_SQL, TENANT, tenantId).stream().findFirst();
        } catch (DataAccessException exception) {
            throw new TenantPersistenceException(exception);
        }
    }

    @Override
    public boolean insertIfAbsent(Tenant tenant) {
        try {
            return !jdbcTemplate.queryForList(INSERT_IF_ABSENT_SQL, UUID.class,
                    tenant.id(), tenant.name(), tenant.status().name()).isEmpty();
        } catch (DataAccessException exception) {
            throw new TenantPersistenceException(exception);
        }
    }
}
