package io.github.piresrenan.orderhub.catalog.adapter.out.persistence.postgresql;

import java.util.Objects;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import io.github.piresrenan.orderhub.catalog.application.port.out.CatalogPersistenceException;
import io.github.piresrenan.orderhub.catalog.application.port.out.CategoryRepository;
import io.github.piresrenan.orderhub.catalog.domain.model.Category;

/**
 * PostgreSQL adapter for tenant-owned Category hierarchy nodes.
 */
public final class PostgreSqlCategoryRepository
        implements CategoryRepository {

    private static final String SAVE_CATEGORY_SQL = """
            INSERT INTO catalog.categories (
                tenant_id,
                id,
                parent_category_id,
                name,
                slug,
                description
            )
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (tenant_id, id)
            DO UPDATE SET
                parent_category_id = EXCLUDED.parent_category_id,
                name = EXCLUDED.name,
                slug = EXCLUDED.slug,
                description = EXCLUDED.description
            """;

    private static final String FIND_CATEGORY_SQL = """
            SELECT
                tenant_id,
                id,
                parent_category_id,
                name,
                slug,
                description
            FROM catalog.categories
            WHERE tenant_id = ?
              AND id = ?
            """;

    private static final String ANCESTOR_CHAIN_SQL = """
            WITH RECURSIVE chain(id, parent_category_id, depth) AS (
                SELECT id, parent_category_id, 1
                FROM catalog.categories
                WHERE tenant_id = ?
                  AND id = ?
                UNION ALL
                SELECT category.id, category.parent_category_id, chain.depth + 1
                FROM catalog.categories AS category
                JOIN chain ON category.id = chain.parent_category_id
                WHERE category.tenant_id = ?
                  AND chain.depth < ?
            )
            SELECT id, parent_category_id
            FROM chain
            ORDER BY depth
            """;

    private static final String SUBTREE_HEIGHT_SQL = """
            WITH RECURSIVE subtree(id, depth) AS (
                SELECT id, 1
                FROM catalog.categories
                WHERE tenant_id = ?
                  AND id = ?
                UNION ALL
                SELECT category.id, subtree.depth + 1
                FROM catalog.categories AS category
                JOIN subtree ON category.parent_category_id = subtree.id
                WHERE category.tenant_id = ?
                  AND subtree.depth < ?
            )
            SELECT COALESCE(MAX(depth), 0)
            FROM subtree
            """;

    private final JdbcTemplate jdbcTemplate;

    public PostgreSqlCategoryRepository(
            JdbcTemplate jdbcTemplate) {

        this.jdbcTemplate =
                Objects.requireNonNull(
                        jdbcTemplate,
                        "jdbcTemplate");
    }

    @Override
    public Category save(
            Category category) {

        Objects.requireNonNull(
                category,
                "category");

        try {
            jdbcTemplate.update(
                    SAVE_CATEGORY_SQL,
                    category.tenantId(),
                    category.id(),
                    category.parentCategoryId(),
                    category.name(),
                    category.slug(),
                    category.description());

            return category;
        } catch (DataAccessException exception) {
            throw new CatalogPersistenceException(
                    exception);
        }
    }

    @Override
    public Optional<Category> findById(
            UUID tenantId,
            UUID categoryId) {

        try {
            var categories =
                    jdbcTemplate.query(
                            FIND_CATEGORY_SQL,
                            (resultSet, rowNumber) ->
                                    Category.create(
                                            resultSet.getObject(
                                                    "id",
                                                    UUID.class),
                                            resultSet.getObject(
                                                    "tenant_id",
                                                    UUID.class),
                                            resultSet.getObject(
                                                    "parent_category_id",
                                                    UUID.class),
                                            resultSet.getString(
                                                    "name"),
                                            resultSet.getString(
                                                    "slug"),
                                            resultSet.getString(
                                                    "description")),
                            tenantId,
                            categoryId);

            return categories.stream()
                    .findFirst();
        } catch (DataAccessException exception) {
            throw new CatalogPersistenceException(
                    exception);
        }
    }

    @Override
    public List<CategoryLink> ancestorChain(
            UUID tenantId,
            UUID categoryId,
            int limit) {

        try {
            return jdbcTemplate.query(
                    ANCESTOR_CHAIN_SQL,
                    (resultSet, rowNumber) ->
                            new CategoryLink(
                                    resultSet.getObject(
                                            "id",
                                            UUID.class),
                                    resultSet.getObject(
                                            "parent_category_id",
                                            UUID.class)),
                    tenantId,
                    categoryId,
                    tenantId,
                    limit);
        } catch (DataAccessException exception) {
            throw new CatalogPersistenceException(
                    exception);
        }
    }

    @Override
    public int subtreeHeight(
            UUID tenantId,
            UUID categoryId,
            int limit) {

        try {
            return jdbcTemplate.queryForObject(
                    SUBTREE_HEIGHT_SQL,
                    Integer.class,
                    tenantId,
                    categoryId,
                    tenantId,
                    limit);
        } catch (DataAccessException exception) {
            throw new CatalogPersistenceException(
                    exception);
        }
    }
}
