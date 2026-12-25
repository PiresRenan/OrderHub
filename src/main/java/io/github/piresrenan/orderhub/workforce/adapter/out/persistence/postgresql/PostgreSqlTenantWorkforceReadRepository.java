package io.github.piresrenan.orderhub.workforce.adapter.out.persistence.postgresql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import io.github.piresrenan.orderhub.workforce.application.port.out.StaffMaterializationPersistenceException;
import io.github.piresrenan.orderhub.workforce.application.port.out.TenantWorkforceReadRepository;

/** Keyset reads of the Workforce schema through its Tenant-scoped unique keys. */
public final class PostgreSqlTenantWorkforceReadRepository implements TenantWorkforceReadRepository {

    private static final String STAFF_FIRST_SQL = """
            SELECT staff.staff_id, staff.user_id, staff.status, staff.created_at,
                   department.department_id, department.name AS department_name,
                   position.position_id, position.title AS position_title, position.authority_band, staff.staff_label
            FROM workforce.staff_profiles staff
            LEFT JOIN workforce.staff_placements placement
              ON placement.tenant_id = staff.tenant_id AND placement.staff_id = staff.staff_id
            LEFT JOIN workforce.departments department
              ON department.tenant_id = placement.tenant_id AND department.department_id = placement.department_id
            LEFT JOIN workforce.job_positions position
              ON position.tenant_id = placement.tenant_id AND position.position_id = placement.position_id
            WHERE staff.tenant_id = ?
            ORDER BY staff.staff_id
            LIMIT ?
            """;

    private static final String STAFF_NEXT_SQL = """
            SELECT staff.staff_id, staff.user_id, staff.status, staff.created_at,
                   department.department_id, department.name AS department_name,
                   position.position_id, position.title AS position_title, position.authority_band, staff.staff_label
            FROM workforce.staff_profiles staff
            LEFT JOIN workforce.staff_placements placement
              ON placement.tenant_id = staff.tenant_id AND placement.staff_id = staff.staff_id
            LEFT JOIN workforce.departments department
              ON department.tenant_id = placement.tenant_id AND department.department_id = placement.department_id
            LEFT JOIN workforce.job_positions position
              ON position.tenant_id = placement.tenant_id AND position.position_id = placement.position_id
            WHERE staff.tenant_id = ? AND staff.staff_id > ?
            ORDER BY staff.staff_id
            LIMIT ?
            """;

    private static final String INTENTS_FIRST_SQL = """
            SELECT intent.intent_id, evidence.action, intent.operation_id, intent.department_id, intent.position_id,
                   intent.initial_role_code,
                   COALESCE(evidence.actor_user_id, intent.issued_by_user_id) AS issued_by_user_id,
                   COALESCE(evidence.occurred_at, intent.created_at) AS issued_at,
                   intent.expires_at, intent.expires_at > now() AS open, intent.staff_label
            FROM workforce.staff_provisioning_intents intent
            LEFT JOIN workforce.provisioning_events evidence
              ON evidence.tenant_id = intent.tenant_id AND evidence.intent_id = intent.intent_id
             AND evidence.action IN ('ISSUED', 'COLD_START_ISSUED')
            WHERE intent.tenant_id = ? AND intent.consumed_at IS NULL AND intent.cancelled_at IS NULL
            ORDER BY intent.intent_id
            LIMIT ?
            """;

    private static final String INTENTS_NEXT_SQL = """
            SELECT intent.intent_id, evidence.action, intent.operation_id, intent.department_id, intent.position_id,
                   intent.initial_role_code,
                   COALESCE(evidence.actor_user_id, intent.issued_by_user_id) AS issued_by_user_id,
                   COALESCE(evidence.occurred_at, intent.created_at) AS issued_at,
                   intent.expires_at, intent.expires_at > now() AS open, intent.staff_label
            FROM workforce.staff_provisioning_intents intent
            LEFT JOIN workforce.provisioning_events evidence
              ON evidence.tenant_id = intent.tenant_id AND evidence.intent_id = intent.intent_id
             AND evidence.action IN ('ISSUED', 'COLD_START_ISSUED')
            WHERE intent.tenant_id = ? AND intent.consumed_at IS NULL AND intent.cancelled_at IS NULL
              AND intent.intent_id > ?
            ORDER BY intent.intent_id
            LIMIT ?
            """;

    private static final String DEPARTMENTS_FIRST_SQL = """
            SELECT department_id, code, name
            FROM workforce.departments
            WHERE tenant_id = ?
            ORDER BY department_id
            LIMIT ?
            """;

    private static final String DEPARTMENTS_NEXT_SQL = """
            SELECT department_id, code, name
            FROM workforce.departments
            WHERE tenant_id = ? AND department_id > ?
            ORDER BY department_id
            LIMIT ?
            """;

    private static final String POSITIONS_FIRST_SQL = """
            SELECT position_id, code, title, authority_band
            FROM workforce.job_positions
            WHERE tenant_id = ?
            ORDER BY position_id
            LIMIT ?
            """;

    private static final String POSITIONS_NEXT_SQL = """
            SELECT position_id, code, title, authority_band
            FROM workforce.job_positions
            WHERE tenant_id = ? AND position_id > ?
            ORDER BY position_id
            LIMIT ?
            """;

    private static final RowMapper<StaffRow> STAFF = (resultSet, rowNumber) -> new StaffRow(
            resultSet.getObject("staff_id", UUID.class), resultSet.getObject("user_id", UUID.class),
            resultSet.getString("status"), instant(resultSet, "created_at"),
            resultSet.getObject("department_id", UUID.class), resultSet.getString("department_name"),
            resultSet.getObject("position_id", UUID.class), resultSet.getString("position_title"),
            resultSet.getString("authority_band"), resultSet.getString("staff_label"));

    private static final RowMapper<IntentRow> INTENT = (resultSet, rowNumber) -> new IntentRow(
            resultSet.getObject("intent_id", UUID.class), resultSet.getString("action"),
            resultSet.getObject("operation_id", UUID.class), resultSet.getObject("department_id", UUID.class),
            resultSet.getObject("position_id", UUID.class), resultSet.getString("initial_role_code"),
            resultSet.getObject("issued_by_user_id", UUID.class), instant(resultSet, "issued_at"),
            instant(resultSet, "expires_at"), resultSet.getBoolean("open"), resultSet.getString("staff_label"));

    private static final RowMapper<DepartmentRow> DEPARTMENT = (resultSet, rowNumber) -> new DepartmentRow(
            resultSet.getObject("department_id", UUID.class), resultSet.getString("code"), resultSet.getString("name"));

    private static final RowMapper<PositionRow> POSITION = (resultSet, rowNumber) -> new PositionRow(
            resultSet.getObject("position_id", UUID.class), resultSet.getString("code"), resultSet.getString("title"),
            resultSet.getString("authority_band"));

    private final JdbcTemplate jdbcTemplate;

    /** Uses the shared JDBC boundary. */
    public PostgreSqlTenantWorkforceReadRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public List<StaffRow> staff(UUID tenantId, UUID afterStaffId, int limit) {
        return read(afterStaffId == null
                ? () -> jdbcTemplate.query(STAFF_FIRST_SQL, STAFF, tenantId, limit)
                : () -> jdbcTemplate.query(STAFF_NEXT_SQL, STAFF, tenantId, afterStaffId, limit));
    }

    @Override
    public List<IntentRow> openIntents(UUID tenantId, UUID afterIntentId, int limit) {
        return read(afterIntentId == null
                ? () -> jdbcTemplate.query(INTENTS_FIRST_SQL, INTENT, tenantId, limit)
                : () -> jdbcTemplate.query(INTENTS_NEXT_SQL, INTENT, tenantId, afterIntentId, limit));
    }

    @Override
    public List<DepartmentRow> departments(UUID tenantId, UUID afterId, int limit) {
        return read(afterId == null
                ? () -> jdbcTemplate.query(DEPARTMENTS_FIRST_SQL, DEPARTMENT, tenantId, limit)
                : () -> jdbcTemplate.query(DEPARTMENTS_NEXT_SQL, DEPARTMENT, tenantId, afterId, limit));
    }

    @Override
    public List<PositionRow> positions(UUID tenantId, UUID afterId, int limit) {
        return read(afterId == null
                ? () -> jdbcTemplate.query(POSITIONS_FIRST_SQL, POSITION, tenantId, limit)
                : () -> jdbcTemplate.query(POSITIONS_NEXT_SQL, POSITION, tenantId, afterId, limit));
    }

    private static <T> List<T> read(java.util.function.Supplier<List<T>> query) {
        try {
            return query.get();
        } catch (DataAccessException exception) {
            throw new StaffMaterializationPersistenceException(exception);
        }
    }

    private static Instant instant(ResultSet resultSet, String column) throws SQLException {
        var value = resultSet.getObject(column, java.time.OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
