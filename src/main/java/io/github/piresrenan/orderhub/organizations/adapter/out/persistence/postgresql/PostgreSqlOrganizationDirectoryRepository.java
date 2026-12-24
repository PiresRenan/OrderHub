package io.github.piresrenan.orderhub.organizations.adapter.out.persistence.postgresql;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import io.github.piresrenan.orderhub.organizations.application.port.out.OrganizationDirectoryRepository;
import io.github.piresrenan.orderhub.organizations.application.port.out.OrganizationPersistenceException;
import io.github.piresrenan.orderhub.organizations.domain.model.Organization;
import io.github.piresrenan.orderhub.organizations.domain.model.OrganizationStatus;

/** Point read, ACTIVE batch read and conflict-free insert of Organizations through explicit SQL. */
public final class PostgreSqlOrganizationDirectoryRepository implements OrganizationDirectoryRepository {

    private static final String FIND_SQL = """
            SELECT id, name, status
            FROM organizations.organizations
            WHERE id = ?
            """;

    private static final String INSERT_IF_ABSENT_SQL = """
            INSERT INTO organizations.organizations (id, name, status)
            VALUES (?, ?, ?)
            ON CONFLICT (id) DO NOTHING
            RETURNING id
            """;

    private static final String FIND_ACTIVE_SQL = """
            SELECT id, name, status
            FROM organizations.organizations
            WHERE id = ANY (?) AND status = 'ACTIVE'
            """;

    private static final RowMapper<Organization> ORGANIZATION = (resultSet, rowNumber) -> Organization.rehydrate(
            resultSet.getObject("id", UUID.class),
            resultSet.getString("name"),
            OrganizationStatus.valueOf(resultSet.getString("status")));

    private final JdbcTemplate jdbcTemplate;

    /** Uses the shared JDBC boundary. */
    public PostgreSqlOrganizationDirectoryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<Organization> find(UUID organizationId) {
        try {
            return jdbcTemplate.query(FIND_SQL, ORGANIZATION, organizationId).stream().findFirst();
        } catch (DataAccessException exception) {
            throw new OrganizationPersistenceException(exception);
        }
    }

    @Override
    public boolean insertIfAbsent(Organization organization) {
        try {
            return !jdbcTemplate.queryForList(INSERT_IF_ABSENT_SQL, UUID.class,
                    organization.id(), organization.name(), organization.status().name()).isEmpty();
        } catch (DataAccessException exception) {
            throw new OrganizationPersistenceException(exception);
        }
    }

    @Override
    public List<Organization> findActive(Collection<UUID> organizationIds) {
        try {
            return jdbcTemplate.query(FIND_ACTIVE_SQL,
                    statement -> statement.setArray(1,
                            statement.getConnection().createArrayOf("uuid", organizationIds.toArray())),
                    ORGANIZATION);
        } catch (DataAccessException exception) {
            throw new OrganizationPersistenceException(exception);
        }
    }
}
