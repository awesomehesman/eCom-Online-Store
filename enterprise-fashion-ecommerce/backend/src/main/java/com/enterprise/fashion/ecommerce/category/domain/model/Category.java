package com.enterprise.fashion.ecommerce.category.domain.model;

import java.util.Objects;

/**
 * Category aggregate root with stable identity, governed label, and taxonomy placement.
 *
 * <p>CATEGORY-C creates roots only with initial CREATED lifecycle state,
 * revision 1, and navigationEligible=false.
 */
public final class Category {

    private final CategoryId id;
    private final CategoryLabel label;
    private final CategoryPlacement placement;
    private final CategoryLifecycle lifecycle;
    private final long revision;
    private final boolean navigationEligible;

    private Category(CategoryId id, CategoryLabel label, CategoryPlacement placement,
                     CategoryLifecycle lifecycle, long revision, boolean navigationEligible) {
        this.id = Objects.requireNonNull(id, "Category ID required");
        this.label = Objects.requireNonNull(label, "Category label required");
        this.placement = Objects.requireNonNull(placement, "Placement required");
        this.lifecycle = Objects.requireNonNull(lifecycle, "Lifecycle required");
        if (revision < 1) {
            throw new IllegalArgumentException("Revision must be positive");
        }
        this.revision = revision;
        this.navigationEligible = navigationEligible;
    }

    /**
     * Creates a new root Category in the initial CREATED state.
     *
     * @param id the pre-allocated Category identifier
     * @param label the prepared display label
     * @return the new Category
     */
    public static Category createRoot(CategoryId id, CategoryLabel label) {
        return new Category(id, label, CategoryPlacement.ROOT, CategoryLifecycle.CREATED, 1, false);
    }

    /**
     * Reconstructs a Category from storage.
     */
    public static Category reconstruct(CategoryId id, CategoryLabel label, CategoryPlacement placement,
                                        CategoryLifecycle lifecycle, long revision, boolean navigationEligible) {
        return new Category(id, label, placement, lifecycle, revision, navigationEligible);
    }

    public CategoryId id() {
        return id;
    }

    public CategoryLabel label() {
        return label;
    }

    public CategoryPlacement placement() {
        return placement;
    }

    public CategoryLifecycle lifecycle() {
        return lifecycle;
    }

    public long revision() {
        return revision;
    }

    public boolean navigationEligible() {
        return navigationEligible;
    }

    /**
     * Returns the closed internal reference representation.
     */
    public CategoryReference reference() {
        return new CategoryReference(id, id.publicReference(), label.display(),
                placement, lifecycle, revision, navigationEligible);
    }
}
