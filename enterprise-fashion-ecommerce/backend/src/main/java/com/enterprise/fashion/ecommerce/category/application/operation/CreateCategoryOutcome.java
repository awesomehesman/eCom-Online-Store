package com.enterprise.fashion.ecommerce.category.application.operation;

import java.util.Objects;

import com.enterprise.fashion.ecommerce.category.domain.model.CategoryReference;

/**
 * Closed outcomes for CreateCategory operation.
 *
 * <p>Success returns the exact initial closed representation. Exact authorized replay
 * returns the same original result. On non-success outcomes, returns only the outcome tag.
 */
public sealed interface CreateCategoryOutcome {

    /**
     * Authorized valid create returns the exact initial closed representation.
     * Exact authorized replay returns the same original result with no second mutation.
     */
    record Created(CategoryReference reference) implements CreateCategoryOutcome {
        public Created {
            Objects.requireNonNull(reference, "Category reference required");
        }
    }

    /** Authorization denied or unverifiable. */
    record Denied() implements CreateCategoryOutcome {}

    /** Invalid input (ID, label, structure). No write occurs. */
    record InvalidInput() implements CreateCategoryOutcome {}

    /**
     * Conflict: duplicate Category ID, duplicate normalized root key, or
     * operation ID already used with different binding.
     */
    record Conflict() implements CreateCategoryOutcome {}

    /** Reliable evidence this attempt could not commit. */
    record Unavailable() implements CreateCategoryOutcome {}

    /**
     * Commit or rollback cannot be established. Recovery may observe by original
     * Category ID and retry only the original operation and binding with fresh authority.
     */
    record Uncertain() implements CreateCategoryOutcome {}
}
