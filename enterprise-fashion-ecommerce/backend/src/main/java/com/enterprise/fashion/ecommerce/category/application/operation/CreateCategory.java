package com.enterprise.fashion.ecommerce.category.application.operation;

import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CategoryAction;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CategoryTaxonomyScope;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CreateCategoryAuthorizationDecision;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CreateCategoryAuthorizationRequest;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryPersistencePort;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryPersistencePort.CategoryCreateRequest;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryPersistencePort.CategoryCreateResult;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryPersistencePort.CategoryDuplicateIdException;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryPersistencePort.CategoryDuplicateKeyException;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryPersistencePort.CommittedOperationEvidence;
import com.enterprise.fashion.ecommerce.category.domain.model.Category;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLabel;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * CreateCategory operation: creates a root Category in the CREATED lifecycle state.
 *
 * <p>Closed inputs: operationId (trusted-caller UUID v4), categoryId, displayLabel.
 * Closed success: CREATED(reference) with exact initial facts. Exact authorized replay
 * returns the same original result with no second mutation.
 *
 * <p>Other outcomes: DENIED, INVALID_INPUT, CONFLICT, UNAVAILABLE, UNCERTAIN.
 *
 * <p>F06: Uses CategoryAuthorizationPort for trusted authorization decisions.
 * F08: No read-before-write race; uses ON CONFLICT DO NOTHING with row-count adjudication.
 * F09: Classifies writes using the owner transaction completion notification.
 */
public final class CreateCategory {

    private final CategoryAuthorizationPort authorization;
    private final CategoryPersistencePort persistence;
    private final TransactionOperations writes;
    private final TransactionOperations reads;

    public CreateCategory(CategoryAuthorizationPort authorization,
                          CategoryPersistencePort persistence,
                          TransactionOperations writes,
                          TransactionOperations reads) {
        this.authorization = Objects.requireNonNull(authorization, "Authorization port required");
        this.persistence = Objects.requireNonNull(persistence, "Persistence port required");
        this.writes = Objects.requireNonNull(writes, "Write transaction required");
        this.reads = Objects.requireNonNull(reads, "Read transaction required");
    }

    /**
     * Creates a Category with trusted authorization evaluation.
     *
     * @param request the creation request with verified principal and operation details
     * @return the creation outcome
     */
    public CreateCategoryOutcome execute(CreateCategoryRequest request) {
        if (request == null || request.categoryId() == null || request.label() == null
                || request.operationId() == null || request.operationId().version() != 4
                || request.operationId().variant() != 2) {
            return new CreateCategoryOutcome.InvalidInput();
        }
        String principal = request.verifiedPrincipalReference();
        if (principal == null || principal.isBlank()) {
            return new CreateCategoryOutcome.Denied();
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return new CreateCategoryOutcome.Unavailable();
        }

        var categoryId = request.categoryId();
        var label = request.label();
        var operationId = request.operationId();
        var scope = CategoryTaxonomyScope.CONTROLLED;
        CreateCategoryAuthorizationDecision decision;
        try {
            decision = authorization.authorizeCreate(new CreateCategoryAuthorizationRequest(
                    principal, scope, categoryId, operationId));
        } catch (RuntimeException failure) {
            return new CreateCategoryOutcome.Unavailable();
        }
        if (!(decision instanceof CreateCategoryAuthorizationDecision.Granted granted)
                || !principal.equals(granted.authorizedPrincipal())
                || !scope.name().equals(granted.authorizedTaxonomyScope())
                || granted.action() != CategoryAction.CREATE_CATEGORY
                || !categoryId.equals(granted.authorizedCategoryId())
                || !operationId.equals(granted.authorizedOperationId())) {
            return new CreateCategoryOutcome.Denied();
        }

        // Build the Category domain object
        Category category = Category.createRoot(categoryId, label);

        // Build persistence request with exact binding
        CategoryCreateRequest createRequest = new CategoryCreateRequest(
                category,
                operationId,
                CategoryTaxonomyScope.CONTROLLED.name(),
                granted.authorizedPrincipal(),
                label.display(),
                label.comparisonKey()
        );

        var write = new CreationCompletion();
        try {
            writes.execute(status -> {
                if (!status.isNewTransaction() || !TransactionSynchronizationManager.isActualTransactionActive()
                        || !TransactionSynchronizationManager.isSynchronizationActive()) {
                    throw new IllegalStateException("Category creation requires a new synchronized transaction");
                }
                TransactionSynchronizationManager.registerSynchronization(write);
                write.entered = true;
                try {
                    write.result = persistence.create(createRequest);
                } catch (CategoryDuplicateIdException | CategoryDuplicateKeyException conflict) {
                    write.businessConflict = true;
                    throw conflict;
                }
                return null;
            });
        } catch (RuntimeException failure) {
            // The transaction manager's completion notification survives a later exception.
        }

        if (!write.entered) return new CreateCategoryOutcome.Unavailable();
        if (write.status == TransactionSynchronization.STATUS_ROLLED_BACK) {
            return write.businessConflict ? new CreateCategoryOutcome.Conflict() : new CreateCategoryOutcome.Unavailable();
        }
        if (write.status != TransactionSynchronization.STATUS_COMMITTED || write.result == null) {
            return new CreateCategoryOutcome.Uncertain();
        }
        return switch (write.result) {
            case CategoryCreateResult.Created() -> new CreateCategoryOutcome.Created(category.reference());
            case CategoryCreateResult.DuplicateId() -> new CreateCategoryOutcome.Conflict();
            case CategoryCreateResult.DuplicateKey() -> new CreateCategoryOutcome.Conflict();
            case CategoryCreateResult.DuplicateOperation() -> handleDuplicateOperation(
                    operationId, categoryId, label, granted.authorizedPrincipal());
        };
    }

    private static final class CreationCompletion implements TransactionSynchronization {
        private boolean entered;
        private boolean businessConflict;
        private CategoryCreateResult result;
        private int status = STATUS_UNKNOWN;

        @Override
        public void afterCompletion(int completionStatus) {
            status = completionStatus;
        }
    }

    private CreateCategoryOutcome handleDuplicateOperation(UUID operationId, CategoryId categoryId,
                                                           CategoryLabel label, String principalReference) {
        try {
            CommittedOperationEvidence evidence = reads.execute(status -> {
                if (!status.isNewTransaction()) {
                    throw new IllegalStateException("Category replay requires an owner transaction");
                }
                return persistence.findCommittedOperation(operationId).orElse(null);
            });
            if (evidence == null || !operationId.equals(evidence.operationId())) {
                return new CreateCategoryOutcome.Unavailable();
            }
            if (!CategoryTaxonomyScope.CONTROLLED.name().equals(evidence.taxonomyScope())
                    || evidence.principalReference() == null || evidence.principalReference().isBlank()) {
                return new CreateCategoryOutcome.Unavailable();
            }
            if (!categoryId.equals(evidence.categoryId()) || !principalReference.equals(evidence.principalReference())
                    || !label.display().equals(evidence.displayLabel())) {
                return new CreateCategoryOutcome.Conflict();
            }
            if (!label.comparisonKey().equals(evidence.comparisonKey())) {
                return new CreateCategoryOutcome.Unavailable();
            }
            return new CreateCategoryOutcome.Created(evidence.reference());
        } catch (RuntimeException failure) {
            return new CreateCategoryOutcome.Unavailable();
        }
    }

    /**
     * Request for CreateCategory operation.
     */
    public record CreateCategoryRequest(
            String verifiedPrincipalReference,
            UUID operationId,
            CategoryId categoryId,
            CategoryLabel label
    ) {
        /**
         * Creates request with pre-parsed values.
         */
        public static CreateCategoryRequest of(String verifiedPrincipal, UUID operationId,
                                                CategoryId categoryId, CategoryLabel label) {
            return new CreateCategoryRequest(verifiedPrincipal, operationId, categoryId, label);
        }

        /**
         * Creates request by parsing raw values.
         *
         * @throws IllegalArgumentException if parsing fails
         */
        public static CreateCategoryRequest parse(String verifiedPrincipal, String operationId,
                                                   String categoryId, String displayLabel) {
            if (operationId == null || operationId.length() != 36) {
                throw new IllegalArgumentException("Invalid Category operation identifier");
            }
            UUID opId = UUID.fromString(operationId);
            if (!operationId.equals(opId.toString()) || opId.version() != 4 || opId.variant() != 2) {
                throw new IllegalArgumentException("Invalid Category operation identifier");
            }
            return new CreateCategoryRequest(verifiedPrincipal, opId,
                    CategoryId.parse(categoryId), CategoryLabel.prepare(displayLabel));
        }
    }
}
