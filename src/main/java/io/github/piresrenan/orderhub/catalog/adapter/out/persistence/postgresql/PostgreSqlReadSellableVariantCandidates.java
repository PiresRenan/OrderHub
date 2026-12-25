package io.github.piresrenan.orderhub.catalog.adapter.out.persistence.postgresql;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.CatalogOrderabilityTechnicalException;
import io.github.piresrenan.orderhub.catalog.application.port.in.orderability.ReadSellableVariantCandidatesUseCase;

/** Reads one window of ACTIVE Variants with their Products in one statement. */
public final class PostgreSqlReadSellableVariantCandidates implements ReadSellableVariantCandidatesUseCase {

    private static final String SELECT = """
            SELECT v.id, v.product_id, v.sku, v.display_name, p.name, p.status = 'ACTIVE' AS product_active
            FROM catalog.product_variants v
            JOIN catalog.products p ON p.tenant_id = v.tenant_id AND p.id = v.product_id
            WHERE v.tenant_id = ?
              AND v.status = 'ACTIVE'
            """;
    static final String FIRST_SQL = SELECT + "ORDER BY v.id LIMIT ?";
    static final String AFTER_SQL = SELECT + "AND v.id > ? ORDER BY v.id LIMIT ?";

    private final JdbcTemplate jdbcTemplate;

    public PostgreSqlReadSellableVariantCandidates(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate");
    }

    @Override
    public List<Candidate> candidates(UUID tenantId, UUID afterId, int rows) {
        Objects.requireNonNull(tenantId, "tenantId");
        try {
            return afterId == null
                    ? jdbcTemplate.query(FIRST_SQL, PostgreSqlReadSellableVariantCandidates::candidate, tenantId, rows)
                    : jdbcTemplate.query(AFTER_SQL, PostgreSqlReadSellableVariantCandidates::candidate, tenantId,
                            afterId, rows);
        } catch (DataAccessException exception) {
            throw new CatalogOrderabilityTechnicalException(exception);
        }
    }

    private static Candidate candidate(ResultSet row, int index) throws SQLException {
        return new Candidate(row.getObject("id", UUID.class), row.getObject("product_id", UUID.class),
                row.getString("sku"), row.getString("name"), row.getString("display_name"),
                row.getBoolean("product_active"));
    }
}
