package com.enterprise.fashion.ecommerce.category.application.operation;

import java.util.Objects;

import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CategoryAction;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CategoryTaxonomyScope;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.ObserveCategoryAuthorizationDecision;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.ObserveCategoryAuthorizationRequest;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryPersistencePort;
import com.enterprise.fashion.ecommerce.category.domain.model.Category;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * ObserveCategoryReference operation: returns the committed facts for an exact Category ID.
 *
 * <p>Closed inputs: categoryId.
 * Closed success: FOUND(reference) from an authoritative committed read.
 *
 * <p>Other outcomes: DENIED, INVALID_INPUT, NOT_FOUND, UNAVAILABLE.
 *
 * <p>F06: Uses CategoryAuthorizationPort for trusted authorization decisions.
 */
public final class ObserveCategoryReference {

    private final CategoryAuthorizationPort authorization;
    private final CategoryPersistencePort persistence;
    private final TransactionOperations reads;

    public ObserveCategoryReference(CategoryAuthorizationPort authorization,
                                     CategoryPersistencePort persistence,
                                     TransactionOperations reads) {
        this.authorization = Objects.requireNonNull(authorization, "Authorization port required");
        this.persistence = Objects.requireNonNull(persistence, "Persistence port required");
        this.reads = Objects.requireNonNull(reads, "Read transaction required");
    }

    /**
     * Observes a Category reference with trusted authorization evaluation.
     *
     * @param request the observation request with verified principal
     * @return the observation outcome
     */
    public ObserveCategoryOutcome execute(ObserveCategoryRequest request) {
        if (request == null || request.categoryId() == null) {
            return new ObserveCategoryOutcome.InvalidInput();
        }
        String principal = request.verifiedPrincipalReference();
        if (principal == null || principal.isBlank()) {
            return new ObserveCategoryOutcome.Denied();
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return new ObserveCategoryOutcome.Unavailable();
        }

        var scope = CategoryTaxonomyScope.CONTROLLED;
        ObserveCategoryAuthorizationDecision decision;
        try {
            decision = authorization.authorizeObserve(new ObserveCategoryAuthorizationRequest(
                    principal, scope, request.categoryId()));
        } catch (RuntimeException failure) {
            return new ObserveCategoryOutcome.Unavailable();
        }
        if (!(decision instanceof ObserveCategoryAuthorizationDecision.Granted granted)
                || !principal.equals(granted.authorizedPrincipal())
                || !scope.name().equals(granted.authorizedTaxonomyScope())
                || granted.action() != CategoryAction.OBSERVE_CATEGORY_REFERENCE
                || !request.categoryId().equals(granted.authorizedCategoryId())) {
            return new ObserveCategoryOutcome.Denied();
        }

        try {
            ObserveCategoryOutcome result = reads.execute(status -> {
                if (!status.isNewTransaction()) {
                    throw new IllegalStateException("Category observation requires an owner transaction");
                }
                Category category = persistence.load(request.categoryId()).orElse(null);
                if (category == null) {
                    return new ObserveCategoryOutcome.NotFound();
                }
                return new ObserveCategoryOutcome.Found(category.reference());
            });
            return result != null ? result : new ObserveCategoryOutcome.Unavailable();
        } catch (RuntimeException failure) {
            return new ObserveCategoryOutcome.Unavailable();
        }
    }

    /**
     * Request for ObserveCategoryReference operation.
     */
    public record ObserveCategoryRequest(
            String verifiedPrincipalReference,
            CategoryId categoryId
    ) {
        /**
         * Creates request with pre-parsed values.
         */
        public static ObserveCategoryRequest of(String verifiedPrincipal, CategoryId categoryId) {
            return new ObserveCategoryRequest(verifiedPrincipal, categoryId);
        }

        /**
         * Creates request by parsing raw values.
         *
         * @throws IllegalArgumentException if parsing fails
         */
        public static ObserveCategoryRequest parse(String verifiedPrincipal, String categoryId) {
            return new ObserveCategoryRequest(verifiedPrincipal, CategoryId.parse(categoryId));
        }
    }
}
