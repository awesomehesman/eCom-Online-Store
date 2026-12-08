package com.enterprise.fashion.ecommerce.search.application;

import java.util.List;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.category.application.api.SearchCategoryEvidence;
import com.enterprise.fashion.ecommerce.category.application.api.SearchCategoryEvidence.*;

/**
 * Tracks cumulative Category batch observations for a single Search request.
 * <p>
 * Under CATEGORY-E budget constraints:
 * <ul>
 *   <li>Maximum 100 Product IDs per batch</li>
 *   <li>Maximum 2 batches per request</li>
 *   <li>Maximum 200 cumulative membership observations</li>
 *   <li>Maximum 2 navigation observations</li>
 * </ul>
 */
final class SearchCategoryAccounting {
    private final UUID categoryId;
    private final List<String> productIds;
    private int batches;
    private long navigationObservations;
    private long membershipObservations;

    SearchCategoryAccounting(UUID categoryId, List<String> productIds) {
        this.categoryId = categoryId;
        this.productIds = List.copyOf(productIds);
    }

    /**
     * Reserves capacity for a batch observation.
     *
     * @return true if the batch can be executed within budget
     */
    boolean reserve() {
        return productIds.size() <= SearchCategoryEvidence.MAX_PRODUCTS_PER_BATCH
                && ++batches <= SearchCategoryEvidence.MAX_BATCHES
                && (long) batches * productIds.size() <= SearchCategoryEvidence.MAX_MEMBERSHIPS;
    }

    /**
     * Accepts and validates a batch result.
     *
     * @param batch The batch result to validate
     * @return true if the batch is valid and within budget
     */
    boolean accept(Batch batch) {
        if (batch == null || batch.navigation() == null) return false;

        // Validate navigation matches request
        if (!categoryId.equals(batch.navigation().categoryId())) return false;

        // Validate memberships match request
        if (batch.memberships().size() != productIds.size()) return false;
        for (int i = 0; i < productIds.size(); i++) {
            var membership = batch.memberships().get(i);
            if (membership == null || !productIds.get(i).equals(membership.productId())) return false;
        }

        // Track cumulative observations
        navigationObservations++;
        membershipObservations += batch.memberships().size();

        // Validate cumulative budget
        return navigationObservations <= SearchCategoryEvidence.MAX_BATCHES
                && membershipObservations <= SearchCategoryEvidence.MAX_MEMBERSHIPS;
    }

    UUID categoryId() {
        return categoryId;
    }

    List<String> productIds() {
        return productIds;
    }

    /**
     * Validates that two batches have matching navigation state (for revalidation).
     *
     * @param before The first batch
     * @param after The second batch
     * @return true if navigation state matches
     */
    static boolean navigationMatches(Batch before, Batch after) {
        if (before == null || after == null) return false;
        if (before.navigation() == null || after.navigation() == null) return false;
        return before.navigation().categoryId().equals(after.navigation().categoryId())
                && before.navigation().state() == after.navigation().state()
                && before.navigation().revision() == after.navigation().revision();
    }

    /**
     * Validates that two batches have matching membership evidence (for revalidation).
     *
     * @param before The first batch
     * @param after The second batch
     * @return true if all memberships match
     */
    static boolean membershipsMatch(Batch before, Batch after) {
        if (before == null || after == null) return false;
        if (before.memberships().size() != after.memberships().size()) return false;
        for (int i = 0; i < before.memberships().size(); i++) {
            var m1 = before.memberships().get(i);
            var m2 = after.memberships().get(i);
            if (!m1.productId().equals(m2.productId())) return false;
            if (!java.util.Objects.equals(m1.categoryId(), m2.categoryId())) return false;
            if (m1.revision() != m2.revision()) return false;
        }
        return true;
    }
}
