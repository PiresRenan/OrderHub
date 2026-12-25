package io.github.piresrenan.orderhub.inventory.adapter.out.persistence.postgresql;

import java.util.Collection;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.inventory.application.port.in.InventoryOperationException;
import io.github.piresrenan.orderhub.inventory.application.port.in.ReadUnitAvailabilityUseCase;

/**
 * Reads policy and positions for a set of Variants in one statement. The conditions mirror the commitment statements
 * of {@link PostgreSqlInventoryPositionRepository}: no policy or no position refuses, DENY needs one unit free and
 * ALLOW_BACKORDER takes any position.
 */
public final class PostgreSqlReadUnitAvailability implements ReadUnitAvailabilityUseCase {

    static final String AVAILABLE_SQL = """
            SELECT position.variant_id
            FROM inventory.inventory_positions AS position
            JOIN inventory.tenant_policies AS tenant_policy ON tenant_policy.tenant_id = position.tenant_id
            WHERE position.tenant_id = ?
              AND position.variant_id = ANY (?)
              AND (tenant_policy.policy = 'ALLOW_BACKORDER'
                   OR (tenant_policy.policy = 'DENY'
                       AND position.on_hand - position.committed - position.safety_stock >= 1))
            """;

    private final JdbcTemplate jdbcTemplate;

    public PostgreSqlReadUnitAvailability(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public Set<UUID> availableForOneUnit(UUID tenantId, Collection<UUID> variantIds) {
        Objects.requireNonNull(tenantId, "tenantId");
        var ids = variantIds.toArray(UUID[]::new);
        var available = new HashSet<UUID>();
        try {
            jdbcTemplate.query(
                    connection -> {
                        var statement = connection.prepareStatement(AVAILABLE_SQL);
                        statement.setObject(1, tenantId);
                        statement.setArray(2, connection.createArrayOf("uuid", ids));
                        return statement;
                    },
                    resultSet -> {
                        available.add(resultSet.getObject("variant_id", UUID.class));
                    });
        } catch (DataAccessException exception) {
            throw new InventoryOperationException(exception);
        }
        return Set.copyOf(available);
    }
}
