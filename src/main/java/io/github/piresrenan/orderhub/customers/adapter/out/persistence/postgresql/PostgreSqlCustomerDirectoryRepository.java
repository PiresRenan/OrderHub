package io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.customers.application.port.in.directory.CustomerDirectoryUseCase.Customer;
import io.github.piresrenan.orderhub.customers.application.port.out.CustomerDirectoryRepository;

/** PostgreSQL profiles and creation evidence; every statement is scoped by Tenant. */
public final class PostgreSqlCustomerDirectoryRepository implements CustomerDirectoryRepository {
    private static final String SELECT = """
            SELECT p.customer_id, p.reference, p.created_at,
                   EXISTS (SELECT 1 FROM customers.customer_account_bindings b
                           WHERE b.tenant_id = p.tenant_id AND b.customer_id = p.customer_id) AS account_linked
            FROM customers.customer_profiles p
            WHERE p.tenant_id = ?
            """;
    static final String FIRST_PAGE_SQL = SELECT + "ORDER BY p.customer_id LIMIT ?";
    static final String NEXT_PAGE_SQL = SELECT + "AND p.customer_id > ? ORDER BY p.customer_id LIMIT ?";
    // A reference names at most one Customer of a Tenant, so there is nothing to order.
    static final String BY_REFERENCE_SQL = SELECT + "AND p.reference = ? LIMIT ?";

    private final JdbcTemplate jdbc;

    /** Requires the application's JDBC template. */
    public PostgreSqlCustomerDirectoryRepository(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override public Optional<Instant> insert(UUID tenantId, UUID customerId, String reference) {
        // No conflict target: the key and the reference are both answered without an error.
        return jdbc.query("""
                INSERT INTO customers.customer_profiles (tenant_id, customer_id, reference) VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING RETURNING created_at
                """, (row, index) -> row.getObject("created_at", OffsetDateTime.class).toInstant(),
                tenantId, customerId, reference).stream().findFirst();
    }

    @Override public Optional<Customer> find(UUID tenantId, UUID customerId) {
        return jdbc.query(SELECT + "AND p.customer_id = ?", PostgreSqlCustomerDirectoryRepository::customer,
                tenantId, customerId).stream().findFirst();
    }

    @Override public List<Customer> page(UUID tenantId, UUID afterId, String reference, int rows) {
        if (reference != null) {
            return jdbc.query(BY_REFERENCE_SQL,
                    PostgreSqlCustomerDirectoryRepository::customer, tenantId, reference, rows);
        }
        if (afterId != null) {
            return jdbc.query(NEXT_PAGE_SQL,
                    PostgreSqlCustomerDirectoryRepository::customer, tenantId, afterId, rows);
        }
        return jdbc.query(FIRST_PAGE_SQL,
                PostgreSqlCustomerDirectoryRepository::customer, tenantId, rows);
    }

    @Override public void appendEstablished(UUID tenantId, UUID customerId, UUID actor, UUID correlationId) {
        jdbc.update("""
                INSERT INTO customers.customer_profile_events
                    (event_id, tenant_id, customer_id, action, actor_user_id, correlation_id)
                VALUES (?, ?, ?, 'ESTABLISHED', ?, ?)
                """, UUID.randomUUID(), tenantId, customerId, actor, correlationId);
    }

    private static Customer customer(ResultSet row, int index) throws SQLException {
        return new Customer(row.getObject("customer_id", UUID.class), row.getString("reference"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(), row.getBoolean("account_linked"));
    }
}
