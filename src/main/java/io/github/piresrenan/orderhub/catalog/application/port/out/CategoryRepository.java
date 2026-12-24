package io.github.piresrenan.orderhub.catalog.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import io.github.piresrenan.orderhub.catalog.domain.model.Category;

/**
 * Persistence boundary for tenant-owned Category hierarchy nodes.
 */
public interface CategoryRepository {

    Category save(
            Category category);

    Optional<Category> findById(
            UUID tenantId,
            UUID categoryId);

    /**
     * Reads the chain of ancestors of one Category with a single bounded query.
     *
     * @param tenantId   owning Tenant
     * @param categoryId Category to start from; it is the first element of the result
     * @param limit      most elements to return
     * @return the Category and then its ancestors, nearest first; empty when the Category does not exist
     */
    List<CategoryLink> ancestorChain(
            UUID tenantId,
            UUID categoryId,
            int limit);

    /**
     * Measures how many levels the subtree of a Category has with a single bounded query.
     *
     * @param tenantId   owning Tenant
     * @param categoryId root of the subtree
     * @param limit      deepest level to count
     * @return levels of the subtree counting the root as one; zero when the Category does not exist
     */
    int subtreeHeight(
            UUID tenantId,
            UUID categoryId,
            int limit);

    /**
     * One step of a hierarchy.
     *
     * @param id               Category
     * @param parentCategoryId its parent, or null for a root
     */
    record CategoryLink(
            UUID id,
            UUID parentCategoryId) {
    }
}
