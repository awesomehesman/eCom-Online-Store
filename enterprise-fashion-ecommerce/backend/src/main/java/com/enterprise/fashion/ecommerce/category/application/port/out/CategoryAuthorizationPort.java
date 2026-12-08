package com.enterprise.fashion.ecommerce.category.application.port.out;

import java.util.UUID;

import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;

/**
 * Category-owned authorization port for trusted decision boundary.
 *
 * <p>Evaluates independently: verifiably established Principal, exact action,
 * taxonomy scope, exact Category ID, and exact operation ID for creation.
 *
 * <p>Staff identity or role alone must not grant access. Absent, unverifiable,
 * mismatched or unauthorized authority must produce denial.
 *
 * <p>Synthetic grant issuance and failure injection remain test-scoped.
 * No normal operational authorization composition in this interface.
 */
public interface CategoryAuthorizationPort {

    /**
     * Evaluates CREATE_CATEGORY authorization for the exact Category and operation.
     *
     * @param request the authorization request with verified principal and action details
     * @return the authorization decision
     */
    CreateCategoryAuthorizationDecision authorizeCreate(CreateCategoryAuthorizationRequest request);

    /**
     * Evaluates OBSERVE_CATEGORY_REFERENCE authorization for the exact Category.
     *
     * @param request the authorization request with verified principal and action details
     * @return the authorization decision
     */
    ObserveCategoryAuthorizationDecision authorizeObserve(ObserveCategoryAuthorizationRequest request);

    /**
     * Request for CREATE_CATEGORY authorization.
     */
    record CreateCategoryAuthorizationRequest(
            String verifiedPrincipalReference,
            CategoryTaxonomyScope taxonomyScope,
            CategoryId categoryId,
            UUID operationId
    ) {
        public CreateCategoryAuthorizationRequest {
            if (verifiedPrincipalReference == null || verifiedPrincipalReference.isBlank()) {
                throw new IllegalArgumentException("Verified principal reference required");
            }
            if (taxonomyScope == null) {
                throw new IllegalArgumentException("Taxonomy scope required");
            }
            if (categoryId == null) {
                throw new IllegalArgumentException("Category ID required");
            }
            if (operationId == null) {
                throw new IllegalArgumentException("Operation ID required");
            }
        }
    }

    /**
     * Request for OBSERVE_CATEGORY_REFERENCE authorization.
     */
    record ObserveCategoryAuthorizationRequest(
            String verifiedPrincipalReference,
            CategoryTaxonomyScope taxonomyScope,
            CategoryId categoryId
    ) {
        public ObserveCategoryAuthorizationRequest {
            if (verifiedPrincipalReference == null || verifiedPrincipalReference.isBlank()) {
                throw new IllegalArgumentException("Verified principal reference required");
            }
            if (taxonomyScope == null) {
                throw new IllegalArgumentException("Taxonomy scope required");
            }
            if (categoryId == null) {
                throw new IllegalArgumentException("Category ID required");
            }
        }
    }

    /**
     * Decision for CREATE_CATEGORY authorization.
     */
    sealed interface CreateCategoryAuthorizationDecision {
        /** Authorization granted for the exact Category and operation. */
        record Granted(String authorizedPrincipal, String authorizedTaxonomyScope, CategoryAction action,
                       CategoryId authorizedCategoryId, UUID authorizedOperationId)
                implements CreateCategoryAuthorizationDecision {}
        /** Authorization denied. */
        record Denied() implements CreateCategoryAuthorizationDecision {}
    }

    /**
     * Decision for OBSERVE_CATEGORY_REFERENCE authorization.
     */
    sealed interface ObserveCategoryAuthorizationDecision {
        /** Authorization granted for the exact Category. */
        record Granted(String authorizedPrincipal, String authorizedTaxonomyScope, CategoryAction action,
                       CategoryId authorizedCategoryId)
                implements ObserveCategoryAuthorizationDecision {}
        /** Authorization denied. */
        record Denied() implements ObserveCategoryAuthorizationDecision {}
    }

    enum CategoryAction {
        CREATE_CATEGORY, OBSERVE_CATEGORY_REFERENCE
    }

    /**
     * Taxonomy scope for Category operations.
     */
    enum CategoryTaxonomyScope {
        CONTROLLED
    }
}
