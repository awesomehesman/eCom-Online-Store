package com.enterprise.fashion.ecommerce.category.application.port.out;

import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.category.domain.model.Category;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryReference;

/**
 * Category persistence port. Category owns the transaction and PostgreSQL storage.
 *
 * <p>All operations require an application-owned transaction boundary.
 * Writes require writable transaction; reads require consistent snapshot.
 */
public interface CategoryPersistencePort {

    /**
     * Atomically creates the Category, its unique identity and root comparison key,
     * successful operation evidence, and audit record. All-or-nothing within caller's transaction.
     *
     * <p>Uses database-backed transactional ordering to serialize operation adjudication.
     * Deferred constraints allow all three inserts to complete before final validation.
     *
     * <p>May throw {@link CategoryDuplicateIdException} or {@link CategoryDuplicateKeyException}
     * to signal constraint violations that require transaction rollback.
     *
     * @param request the creation request with Category, operation binding, and audit details
     * @return the creation result
     * @throws CategoryDuplicateIdException if category ID violates uniqueness (requires rollback)
     * @throws CategoryDuplicateKeyException if comparison key violates uniqueness (requires rollback)
     */
    CategoryCreateResult create(CategoryCreateRequest request);

    /**
     * Loads a Category by ID. Requires a consistent snapshot transaction.
     *
     * <p>Validates reconstructed committed facts. Rejects noncanonical stored display labels,
     * inconsistent comparison keys, invalid identifiers, and unsupported lifecycle/revision/navigation state.
     *
     * @param id the Category ID
     * @return the Category if exists, empty if not found
     */
    Optional<Category> load(CategoryId id);

    /**
     * Finds committed operation, Category and required audit evidence in one consistent snapshot.
     * Used for idempotent replay detection with exact binding validation.
     *
     * @param operationId the operation ID
     * @return the committed operation evidence if exists
     */
    Optional<CommittedOperationEvidence> findCommittedOperation(UUID operationId);

    /**
     * Request for atomic Category creation with operation binding and audit.
     */
    record CategoryCreateRequest(
            Category category,
            UUID operationId,
            String taxonomyScope,
            String principalReference,
            String displayLabel,
            String comparisonKey
    ) {
        public CategoryCreateRequest {
            if (category == null) throw new IllegalArgumentException("Category required");
            if (operationId == null) throw new IllegalArgumentException("Operation ID required");
            if (taxonomyScope == null || taxonomyScope.isBlank()) throw new IllegalArgumentException("Taxonomy scope required");
            if (principalReference == null || principalReference.isBlank()) throw new IllegalArgumentException("Principal reference required");
            if (displayLabel == null || displayLabel.isBlank()) throw new IllegalArgumentException("Display label required");
            if (comparisonKey == null || comparisonKey.isBlank()) throw new IllegalArgumentException("Comparison key required");
        }
    }

    /**
     * Committed operation evidence for exact replay binding validation.
     */
    record CommittedOperationEvidence(
            UUID operationId,
            CategoryId categoryId,
            String taxonomyScope,
            String principalReference,
            String displayLabel,
            String comparisonKey,
            CategoryReference reference
    ) {}

    /**
     * Result of a Category creation attempt.
     */
    sealed interface CategoryCreateResult {
        /**
         * Category created successfully. Operation evidence and audit recorded atomically.
         */
        record Created() implements CategoryCreateResult {}

        /**
         * Duplicate Category ID.
         */
        record DuplicateId() implements CategoryCreateResult {}

        /**
         * Duplicate normalized root comparison key.
         */
        record DuplicateKey() implements CategoryCreateResult {}

        /**
         * Operation ID already committed (regardless of binding).
         * Caller must check committed evidence for exact replay vs. conflict.
         */
        record DuplicateOperation() implements CategoryCreateResult {}
    }

    /**
     * Thrown when category ID violates uniqueness constraint.
     * Causes transaction rollback. Application layer catches and returns Conflict.
     */
    class CategoryDuplicateIdException extends RuntimeException {
        public CategoryDuplicateIdException() {
            super("Duplicate category ID");
        }
    }

    /**
     * Thrown when comparison key violates uniqueness constraint.
     * Causes transaction rollback. Application layer catches and returns Conflict.
     */
    class CategoryDuplicateKeyException extends RuntimeException {
        public CategoryDuplicateKeyException() {
            super("Duplicate category comparison key");
        }
    }
}
