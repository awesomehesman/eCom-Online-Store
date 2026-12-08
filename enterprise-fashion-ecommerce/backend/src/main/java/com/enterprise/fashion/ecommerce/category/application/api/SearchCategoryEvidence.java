package com.enterprise.fashion.ecommerce.category.application.api;

import java.util.List;
import java.util.UUID;

/**
 * Category-owned evidence API for Search consumption.
 * <p>
 * This is the narrow, authorized contract through which Search may observe Category
 * navigation and membership evidence. It follows the same ownership pattern as
 * {@link com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence}.
 * <p>
 * Key properties:
 * <ul>
 *   <li>Category owns this interface and its implementation.</li>
 *   <li>Search consumes this interface without access to Category internals.</li>
 *   <li>No mutation operations are exposed.</li>
 *   <li>No direct persistence access is exposed.</li>
 *   <li>Authorization is Category-controlled, not caller-issued.</li>
 *   <li>Cleanup uncertainty is distinguishable from ordinary unavailability.</li>
 * </ul>
 * <p>
 * Budget constraints per CATEGORY-E:
 * <ul>
 *   <li>Maximum 100 Product IDs per batch observation</li>
 *   <li>Maximum 2 batches per Search request</li>
 *   <li>Maximum 200 cumulative membership observations</li>
 *   <li>Maximum 2 navigation observations</li>
 * </ul>
 *
 * @see com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence
 */
@FunctionalInterface
public interface SearchCategoryEvidence {
    /** Maximum Product IDs per batch observation. */
    int MAX_PRODUCTS_PER_BATCH = 100;
    /** Maximum batches per Search request. */
    int MAX_BATCHES = 2;
    /** Maximum cumulative membership observations per request. */
    int MAX_MEMBERSHIPS = MAX_PRODUCTS_PER_BATCH * MAX_BATCHES;

    /**
     * Observes Category navigation state and membership evidence for the given Product IDs.
     * <p>
     * The caller must provide the Search deadline. Category will consume only the remaining
     * applicable allowance without allocating a fresh 500ms budget.
     *
     * @param categoryId The exact Category ID (must be v4 UUID, variant 2)
     * @param productIds The Product IDs to check membership for (max 100, no duplicates)
     * @param deadlineNanos The absolute Search deadline in nanos (System.nanoTime() based)
     * @return Category evidence or a failure outcome
     */
    Result observe(UUID categoryId, List<String> productIds, long deadlineNanos);

    /** Sealed result hierarchy for type-safe handling. */
    sealed interface Result permits Batch, InvalidRequest, Denied, Unavailable, CleanupUnconfirmed {}

    /**
     * Navigation state for the requested Category.
     */
    enum NavigationState {
        /** Category does not exist. */
        NOT_FOUND,
        /** Category exists but is not enabled for navigation. */
        NOT_ENABLED,
        /** Category is enabled for navigation. */
        ENABLED,
        /** Category was enabled but withdrawn from navigation. */
        WITHDRAWN
    }

    /**
     * Navigation evidence for the Category.
     *
     * @param categoryId The exact Category ID
     * @param state The navigation state
     * @param revision The navigation revision (0 for NOT_FOUND/NOT_ENABLED, 1 for ENABLED, 2 for WITHDRAWN)
     */
    record NavigationEvidence(UUID categoryId, NavigationState state, long revision) {
        /**
         * Returns true if the Category is eligible for discovery (ENABLED state).
         */
        public boolean eligibleForDiscovery() {
            return state == NavigationState.ENABLED;
        }

        @Override
        public String toString() {
            return "NavigationEvidence[redacted]";
        }
    }

    /**
     * Membership evidence for a single Product.
     *
     * @param productId The exact Product ID
     * @param categoryId The Category the Product is assigned to, or null if unclassified
     * @param revision The membership revision (0 for never classified)
     */
    record MembershipEvidence(String productId, UUID categoryId, long revision) {
        /**
         * Returns true if this Product is currently a direct member of the given Category.
         */
        public boolean memberOf(UUID targetCategoryId) {
            return targetCategoryId != null && targetCategoryId.equals(categoryId);
        }

        @Override
        public String toString() {
            return "MembershipEvidence[redacted]";
        }
    }

    /**
     * Successful batch observation result.
     *
     * @param navigation The navigation evidence for the Category
     * @param memberships The membership evidence for each requested Product ID, in request order
     */
    record Batch(NavigationEvidence navigation, List<MembershipEvidence> memberships) implements Result {
        public Batch {
            memberships = List.copyOf(memberships);
        }

        @Override
        public String toString() {
            return "CategoryBatch[redacted]";
        }
    }

    /** Invalid input (null values, oversized batch, malformed IDs, duplicate IDs). */
    record InvalidRequest() implements Result {}

    /** Authorization denied (principal, taxonomy, purpose, or exact subject mismatch). */
    record Denied() implements Result {}

    /** Evidence unavailable (timeout, infrastructure failure, inconsistent state). Cleanup is confirmed. */
    record Unavailable() implements Result {}

    /**
     * Cleanup unconfirmed after potential effect.
     * <p>
     * The caller must not release admission capacity when this is returned.
     * Category's own permit quarantine handles its internal capacity.
     */
    record CleanupUnconfirmed() implements Result {}
}
