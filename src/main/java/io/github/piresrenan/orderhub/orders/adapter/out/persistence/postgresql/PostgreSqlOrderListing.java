package io.github.piresrenan.orderhub.orders.adapter.out.persistence.postgresql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.orders.application.port.out.OrderListingRepository;
import io.github.piresrenan.orderhub.orders.application.port.out.OrderPersistenceException;
import io.github.piresrenan.orderhub.orders.domain.model.OrderStatus;

/**
 * Keyset reads of Order headers. Each page is one statement; the date of the cursor is read by that statement
 * inside the listed scope, so a foreign cursor compares with nothing and gives no rows.
 */
public final class PostgreSqlOrderListing
        implements OrderListingRepository {

    private static final String SELECT = """
            SELECT id, customer_id, status, created_at, currency_code, total_minor_units
            FROM orders.orders
            WHERE tenant_id = ?
            """;

    private static final String ORDER = """
            ORDER BY created_at DESC, id DESC
            LIMIT ?
            """;

    static final String CUSTOMER_FIRST_SQL = SELECT + "  AND customer_id = ?\n" + ORDER;

    static final String CUSTOMER_BEFORE_SQL = SELECT + """
              AND customer_id = ?
              AND (created_at, id) < (
                    SELECT created_at, id FROM orders.orders
                    WHERE tenant_id = ? AND customer_id = ? AND id = ?)
            """ + ORDER;

    static final String TENANT_FIRST_SQL = SELECT + ORDER;

    static final String TENANT_BEFORE_SQL = SELECT + """
              AND (created_at, id) < (
                    SELECT created_at, id FROM orders.orders
                    WHERE tenant_id = ? AND id = ?)
            """ + ORDER;

    private final JdbcTemplate jdbcTemplate;

    public PostgreSqlOrderListing(
            JdbcTemplate jdbcTemplate) {

        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public List<Row> customerOrders(UUID tenantId, UUID customerId, UUID beforeId, int limit) {
        return beforeId == null
                ? query(CUSTOMER_FIRST_SQL, tenantId, customerId, limit)
                : query(CUSTOMER_BEFORE_SQL, tenantId, customerId, tenantId, customerId, beforeId, limit);
    }

    @Override
    public List<Row> tenantOrders(UUID tenantId, UUID beforeId, int limit) {
        return beforeId == null
                ? query(TENANT_FIRST_SQL, tenantId, limit)
                : query(TENANT_BEFORE_SQL, tenantId, tenantId, beforeId, limit);
    }

    private List<Row> query(String sql, Object... arguments) {
        try {
            return jdbcTemplate.query(sql, (resultSet, rowNumber) -> row(resultSet), arguments);
        } catch (DataAccessException exception) {
            throw new OrderPersistenceException(exception);
        }
    }

    private static Row row(ResultSet resultSet) throws SQLException {
        return new Row(
                resultSet.getObject("id", UUID.class),
                resultSet.getObject("customer_id", UUID.class),
                OrderStatus.valueOf(resultSet.getString("status")),
                resultSet.getObject("created_at", OffsetDateTime.class).toInstant(),
                resultSet.getString("currency_code"),
                resultSet.getObject("total_minor_units", Long.class));
    }
}
