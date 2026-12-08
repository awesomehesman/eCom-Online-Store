package com.enterprise.fashion.ecommerce.category.application.operation;

import java.util.Objects;

import com.enterprise.fashion.ecommerce.category.domain.model.CategoryReference;

/**
 * Closed outcomes for ObserveCategoryReference operation.
 *
 * <p>FOUND returns the committed facts from an authoritative read.
 * NOT_FOUND requires an authorized, complete, reliable read with no committed record.
 * On non-success outcomes, returns only the outcome tag.
 */
public sealed interface ObserveCategoryOutcome {

    /**
     * Exact authorized observation returns the committed facts.
     */
    record Found(CategoryReference reference) implements ObserveCategoryOutcome {
        public Found {
            Objects.requireNonNull(reference, "Category reference required");
        }
    }

    /** Authorization denied or unverifiable. */
    record Denied() implements ObserveCategoryOutcome {}

    /** Invalid Category ID. */
    record InvalidInput() implements ObserveCategoryOutcome {}

    /**
     * Authorized, complete, reliable read with no committed record.
     * Cannot assert an in-flight creation will never commit and cannot establish a retry grant.
     */
    record NotFound() implements ObserveCategoryOutcome {}

    /**
     * Read failure, invalid stored evidence, or unresolved read currentness.
     * Observation cannot fabricate absence or presence.
     */
    record Unavailable() implements ObserveCategoryOutcome {}
}
