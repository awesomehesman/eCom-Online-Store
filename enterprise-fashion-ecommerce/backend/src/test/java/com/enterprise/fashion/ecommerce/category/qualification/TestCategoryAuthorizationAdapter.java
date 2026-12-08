package com.enterprise.fashion.ecommerce.category.qualification;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;

/**
 * Test-scoped authorization adapter for Category qualification testing.
 *
 * <p>Provides synthetic grant issuance for controlled testing scenarios.
 * NOT for production use - this adapter allows explicit grant configuration.
 *
 * <p>F06 compliance: Synthetic grant issuance remains test-scoped only.
 */
public final class TestCategoryAuthorizationAdapter implements CategoryAuthorizationPort {

    private final String testPrincipal;
    private final Set<String> additionalPrincipals = new HashSet<>();
    private Predicate<CreateCategoryAuthorizationRequest> createPolicy = request -> true;
    private Predicate<ObserveCategoryAuthorizationRequest> observePolicy = request -> true;
    private boolean failNextCreate = false;
    private boolean failNextObserve = false;

    public TestCategoryAuthorizationAdapter(String testPrincipal) {
        this.testPrincipal = Objects.requireNonNull(testPrincipal, "Test principal required");
    }

    /**
     * Creates an adapter that grants all authorization requests for the given principal.
     */
    public static TestCategoryAuthorizationAdapter grantAll(String principal) {
        return new TestCategoryAuthorizationAdapter(principal);
    }

    /**
     * Creates an adapter that denies all authorization requests.
     */
    public static TestCategoryAuthorizationAdapter denyAll(String principal) {
        TestCategoryAuthorizationAdapter adapter = new TestCategoryAuthorizationAdapter(principal);
        adapter.createPolicy = request -> false;
        adapter.observePolicy = request -> false;
        return adapter;
    }

    /**
     * Configures the adapter to grant CREATE_CATEGORY for the exact Category and operation.
     */
    public TestCategoryAuthorizationAdapter grantCreate(CategoryId categoryId, UUID operationId) {
        Objects.requireNonNull(categoryId, "Category ID required");
        Objects.requireNonNull(operationId, "Operation ID required");
        this.createPolicy = request ->
                request.categoryId().equals(categoryId) && request.operationId().equals(operationId);
        return this;
    }

    /**
     * Configures the adapter to grant OBSERVE_CATEGORY_REFERENCE for the exact Category.
     */
    public TestCategoryAuthorizationAdapter grantObserve(CategoryId categoryId) {
        Objects.requireNonNull(categoryId, "Category ID required");
        this.observePolicy = request -> request.categoryId().equals(categoryId);
        return this;
    }

    /**
     * Configures the adapter to grant CREATE_CATEGORY for any Category and operation.
     */
    public TestCategoryAuthorizationAdapter grantAnyCreate() {
        this.createPolicy = request -> true;
        return this;
    }

    /**
     * Configures the adapter to grant OBSERVE_CATEGORY_REFERENCE for any Category.
     */
    public TestCategoryAuthorizationAdapter grantAnyObserve() {
        this.observePolicy = request -> true;
        return this;
    }

    /**
     * F07: Configures the adapter to also grant all operations for an additional principal.
     * Supports testing replay binding validation with different actors.
     */
    public TestCategoryAuthorizationAdapter grantAllForPrincipal(String principal) {
        Objects.requireNonNull(principal, "Principal required");
        additionalPrincipals.add(principal);
        return this;
    }

    /**
     * Configures the adapter to deny the next CREATE_CATEGORY request (failure injection).
     */
    public TestCategoryAuthorizationAdapter failNextCreate() {
        this.failNextCreate = true;
        return this;
    }

    /**
     * Configures the adapter to deny the next OBSERVE_CATEGORY_REFERENCE request (failure injection).
     */
    public TestCategoryAuthorizationAdapter failNextObserve() {
        this.failNextObserve = true;
        return this;
    }

    @Override
    public CreateCategoryAuthorizationDecision authorizeCreate(CreateCategoryAuthorizationRequest request) {
        Objects.requireNonNull(request, "Request required");

        // Check failure injection
        if (failNextCreate) {
            failNextCreate = false;
            return new CreateCategoryAuthorizationDecision.Denied();
        }

        // Validate principal matches primary or additional principals
        String requestPrincipal = request.verifiedPrincipalReference();
        if (!requestPrincipal.equals(testPrincipal) && !additionalPrincipals.contains(requestPrincipal)) {
            return new CreateCategoryAuthorizationDecision.Denied();
        }

        // Apply configured policy
        if (!createPolicy.test(request)) {
            return new CreateCategoryAuthorizationDecision.Denied();
        }

        return new CreateCategoryAuthorizationDecision.Granted(
                requestPrincipal, request.taxonomyScope().name(), CategoryAction.CREATE_CATEGORY,
                request.categoryId(),
                request.operationId()
        );
    }

    @Override
    public ObserveCategoryAuthorizationDecision authorizeObserve(ObserveCategoryAuthorizationRequest request) {
        Objects.requireNonNull(request, "Request required");

        // Check failure injection
        if (failNextObserve) {
            failNextObserve = false;
            return new ObserveCategoryAuthorizationDecision.Denied();
        }

        // Validate principal matches primary or additional principals
        String requestPrincipal = request.verifiedPrincipalReference();
        if (!requestPrincipal.equals(testPrincipal) && !additionalPrincipals.contains(requestPrincipal)) {
            return new ObserveCategoryAuthorizationDecision.Denied();
        }

        // Apply configured policy
        if (!observePolicy.test(request)) {
            return new ObserveCategoryAuthorizationDecision.Denied();
        }

        return new ObserveCategoryAuthorizationDecision.Granted(
                requestPrincipal, request.taxonomyScope().name(), CategoryAction.OBSERVE_CATEGORY_REFERENCE,
                request.categoryId()
        );
    }

    /**
     * Resets the adapter to grant-all state.
     */
    public TestCategoryAuthorizationAdapter reset() {
        this.createPolicy = request -> true;
        this.observePolicy = request -> true;
        this.failNextCreate = false;
        this.failNextObserve = false;
        this.additionalPrincipals.clear();
        return this;
    }
}
