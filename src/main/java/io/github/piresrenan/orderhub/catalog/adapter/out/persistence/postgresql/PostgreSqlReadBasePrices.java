package io.github.piresrenan.orderhub.catalog.adapter.out.persistence.postgresql;

import java.sql.Array;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.CatalogOrderabilityTechnicalException;
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ReadBasePricesUseCase;

/**
 * Reads the base prices of a set of Variants in one statement, inside the caller's transaction.
 */
public final class PostgreSqlReadBasePrices
        implements ReadBasePricesUseCase {

    private static final String PRICES_SQL = """
            SELECT variant_id, minor_units
            FROM catalog.variant_base_prices
            WHERE tenant_id = ?
              AND currency_code = ?
              AND variant_id = ANY (?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public PostgreSqlReadBasePrices(
            JdbcTemplate jdbcTemplate) {

        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public Map<UUID, Long> basePrices(
            UUID tenantId,
            String currencyCode,
            Collection<UUID> variantIds) {

        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(currencyCode, "currencyCode");
        var ids = variantIds.stream().distinct().toArray(UUID[]::new);
        var prices = new HashMap<UUID, Long>();

        try {
            jdbcTemplate.query(
                    connection -> {
                        Array array = connection.createArrayOf("uuid", ids);
                        var statement = connection.prepareStatement(PRICES_SQL);
                        statement.setObject(1, tenantId);
                        statement.setString(2, currencyCode);
                        statement.setArray(3, array);
                        return statement;
                    },
                    resultSet -> {
                        prices.put(
                                resultSet.getObject("variant_id", UUID.class),
                                resultSet.getLong("minor_units"));
                    });
        } catch (DataAccessException exception) {
            throw new CatalogOrderabilityTechnicalException(exception);
        }

        return Map.copyOf(prices);
    }
}
