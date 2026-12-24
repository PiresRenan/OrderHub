package io.github.piresrenan.orderhub.catalog.application.service;

import java.util.HashSet;
import java.util.Objects;
import java.util.UUID;

import io.github.piresrenan.orderhub.catalog.application.port.in.CategoryDepthExceededException;
import io.github.piresrenan.orderhub.catalog.application.port.in.CategoryHierarchyViolationException;
import io.github.piresrenan.orderhub.catalog.application.port.in.SaveCategoryUseCase;
import io.github.piresrenan.orderhub.catalog.application.port.out.CategoryHierarchyMutationExecutor;
import io.github.piresrenan.orderhub.catalog.application.port.out.CategoryRepository;
import io.github.piresrenan.orderhub.catalog.domain.model.Category;

/**
 * Validates and persists Category hierarchy mutations inside one tenant-scoped
 * atomic consistency boundary.
 */
public final class SaveCategoryService
        implements SaveCategoryUseCase {

    private final CategoryRepository categoryRepository;
    private final CategoryHierarchyMutationExecutor mutationExecutor;

    public SaveCategoryService(
            CategoryRepository categoryRepository,
            CategoryHierarchyMutationExecutor mutationExecutor) {

        this.categoryRepository =
                Objects.requireNonNull(
                        categoryRepository,
                        "categoryRepository");

        this.mutationExecutor =
                Objects.requireNonNull(
                        mutationExecutor,
                        "mutationExecutor");
    }

    @Override
    public Category save(
            Category category) {

        Objects.requireNonNull(
                category,
                "category");

        return mutationExecutor.execute(
                category.tenantId(),
                () -> {

                    validateHierarchy(
                            category);

                    return categoryRepository.save(
                            category);
                });
    }

    private void validateHierarchy(
            Category candidate) {

        var parentCategoryId =
                candidate.parentCategoryId();

        if (parentCategoryId == null) {
            return;
        }

        var limit =
                CategoryDepthExceededException.MAXIMUM_DEPTH + 1;

        /*
         * One bounded query returns the proposed parent and its ancestors,
         * nearest first. The list must be a straight chain: it starts at the
         * parent, each element is the parent of the one before, and it never
         * meets the candidate (a cycle) or the same Category twice (a chain
         * that was already cyclic). A chain that ends before the root without
         * a missing link means the parent, or an ancestor, is absent.
         */
        var chain =
                categoryRepository.ancestorChain(
                        candidate.tenantId(),
                        parentCategoryId,
                        limit);

        if (chain.isEmpty()) {

            throw new CategoryHierarchyViolationException();
        }

        var visitedCategoryIds =
                new HashSet<UUID>();

        visitedCategoryIds.add(
                candidate.id());

        var expectedCategoryId =
                parentCategoryId;

        for (var link : chain) {

            if (!link.id().equals(
                    expectedCategoryId)
                    || !visitedCategoryIds.add(
                            link.id())) {

                throw new CategoryHierarchyViolationException();
            }

            expectedCategoryId =
                    link.parentCategoryId();
        }

        if (chain.size() < limit
                && expectedCategoryId != null) {

            throw new CategoryHierarchyViolationException();
        }

        /*
         * The new depth of the deepest node is the depth of the parent plus
         * the height of what moves with the candidate (one for a new leaf).
         */
        var movedHeight =
                Math.max(
                        1,
                        categoryRepository.subtreeHeight(
                                candidate.tenantId(),
                                candidate.id(),
                                CategoryDepthExceededException.MAXIMUM_DEPTH));

        if (chain.size() + movedHeight
                > CategoryDepthExceededException.MAXIMUM_DEPTH) {

            throw new CategoryDepthExceededException();
        }
    }
}
