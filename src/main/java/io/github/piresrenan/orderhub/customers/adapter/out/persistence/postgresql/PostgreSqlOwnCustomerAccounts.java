package io.github.piresrenan.orderhub.customers.adapter.out.persistence.postgresql;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.customers.application.port.in.CustomerAccountBindingTechnicalException;
import io.github.piresrenan.orderhub.customers.application.port.in.ListOwnCustomerAccountsUseCase;

/** Reads the Customer accounts of one User in one statement. */
public final class PostgreSqlOwnCustomerAccounts implements ListOwnCustomerAccountsUseCase {

    static final String ACCOUNTS_SQL = """
            SELECT b.customer_id, p.reference
            FROM customers.customer_account_bindings b
            JOIN customers.customer_profiles p ON p.tenant_id = b.tenant_id AND p.customer_id = b.customer_id
            WHERE b.tenant_id = ?
              AND b.user_id = ?
            ORDER BY b.customer_id
            LIMIT ?
            """;

    private final JdbcTemplate jdbc;

    /** Requires the application's JDBC template. */
    public PostgreSqlOwnCustomerAccounts(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override public List<Account> accounts(UUID tenantId, UUID userId) {
        Objects.requireNonNull(tenantId);
        Objects.requireNonNull(userId);
        try {
            return jdbc.query(ACCOUNTS_SQL,
                    (row, index) -> new Account(row.getObject("customer_id", UUID.class), row.getString("reference")),
                    tenantId, userId, MAXIMUM_ACCOUNTS);
        } catch (DataAccessException exception) {
            throw new CustomerAccountBindingTechnicalException(exception);
        }
    }
}
