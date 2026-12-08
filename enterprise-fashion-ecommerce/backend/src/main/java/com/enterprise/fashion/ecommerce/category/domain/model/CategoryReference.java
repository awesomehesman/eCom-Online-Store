package com.enterprise.fashion.ecommerce.category.domain.model;

import java.util.Objects;

/**
 * Closed internal Category reference containing exact committed facts.
 * Returned on successful creation and observation.
 *
 * <p>Contains exactly: categoryId, publicReference, displayLabel, placement (ROOT),
 * lifecycle (CREATED), revision (positive integer, initially 1), and navigationEligible (false).
 */
public record CategoryReference(
        CategoryId categoryId,
        String publicReference,
        String displayLabel,
        CategoryPlacement placement,
        CategoryLifecycle lifecycle,
        long revision,
        boolean navigationEligible
) {
    public CategoryReference {
        Objects.requireNonNull(categoryId, "Category ID required");
        Objects.requireNonNull(publicReference, "Public reference required");
        Objects.requireNonNull(displayLabel, "Display label required");
        Objects.requireNonNull(placement, "Placement required");
        Objects.requireNonNull(lifecycle, "Lifecycle required");
        if (revision < 1) {
            throw new IllegalArgumentException("Revision must be positive");
        }
    }

    /**
     * Creates initial reference for a newly created root Category.
     */
    public static CategoryReference initialRoot(CategoryId id, String displayLabel) {
        return new CategoryReference(
                id,
                id.publicReference(),
                displayLabel,
                CategoryPlacement.ROOT,
                CategoryLifecycle.CREATED,
                1,
                false
        );
    }
}
