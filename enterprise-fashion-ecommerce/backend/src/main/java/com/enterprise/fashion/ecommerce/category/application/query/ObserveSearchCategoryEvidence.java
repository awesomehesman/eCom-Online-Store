package com.enterprise.fashion.ecommerce.category.application.query;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongFunction;

import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.enterprise.fashion.ecommerce.category.application.api.SearchCategoryEvidence;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.BatchRequest;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Action;

/**
 * Category-owned implementation of the Search evidence API.
 * <p>
 * This is the <b>canonical</b> Category-owned Search evidence execution path (FIX-E1-F01).
 * Search MUST NOT use alternative paths that bypass these controls:
 * <ul>
 *   <li>Exact caller and subject authorization via Category's own authority</li>
 *   <li>Caller absolute deadline propagation (no fresh 500ms budget allocation)</li>
 *   <li>Category local execution limits preserved</li>
 *   <li>Actual terminal JDBC deadline enforcement via SET statement_timeout</li>
 *   <li>Typed cleanup uncertainty via {@link CleanupUnconfirmed}</li>
 * </ul>
 * <p>
 * <b>FIX-E1-F02 (Shared Owner Admission):</b> This implementation uses the shared admission
 * semaphore provided by the owner (CategoryLifecycleOperations) rather than maintaining its
 * own. This ensures the governed Category admission boundary is enforced across applicable
 * Category lifecycle and Search evidence operations.
 * <p>
 * <b>FIX-E1-F03 (Cleanup Uncertainty):</b> Active workers or unresolved transactions are
 * represented as {@link CleanupUnconfirmed} rather than ordinary {@link Unavailable}.
 * Both owner and Search admission quarantine guarantees are preserved.
 *
 * @see SearchCategoryEvidence
 */
public final class ObserveSearchCategoryEvidence implements SearchCategoryEvidence {
    private static final String PRINCIPAL = "search-category-evidence";
    private static final String TAXONOMY = "CONTROLLED";
    private static final String PURPOSE = "SEARCH_CATEGORY_FILTER";

    /**
     * Shared admission permits with Category lifecycle operations (FIX-E1-F02).
     * <p>
     * The semaphore is provided by the owner at construction time, ensuring:
     * <ul>
     *   <li>Two permits total shared across lifecycle mutations and Search observations</li>
     *   <li>No admission queue (tryAcquire, not acquire)</li>
     *   <li>Actual cleanup confirmation before permit release</li>
     *   <li>Unconfirmed cleanup quarantine (permit retained indefinitely)</li>
     * </ul>
     */
    private final Semaphore permits;

    private final Authority authority;
    private final Store store;
    private final TransactionOperations reads;

    /**
     * Authorization contract for batch observations.
     */
    public interface Authority {
        /**
         * Authorizes a batch observation request.
         *
         * @param request The batch request to authorize
         * @return The authorized request if approved, null otherwise
         */
        BatchRequest authorizeBatch(BatchRequest request);
    }

    /**
     * Store contract for reading Category evidence.
     */
    public interface Store {
        /**
         * Sets the query budget deadline via SET statement_timeout.
         * This provides actual terminal JDBC deadline enforcement.
         */
        void budget(long deadline);

        /**
         * Reads batch evidence for the given request.
         * This method is named differently from CategoryLifecycleOperations.Store.batch()
         * to avoid ambiguity when the same class implements both interfaces.
         *
         * @param request The batch request
         * @param deadline The work deadline in nanos
         * @return The batch evidence, or null if unavailable
         */
        BatchEvidence batchForSearch(BatchRequest request, long deadline);
    }

    /**
     * Store result types matching CategoryLifecycleOperations.
     */
    public enum NavigationState { NOT_FOUND, NOT_ENABLED, ENABLED, WITHDRAWN }
    public record NavigationEvidence(UUID categoryId, NavigationState state, long revision) {}
    public record MembershipEvidence(String productId, UUID categoryId, long revision) {}
    public record BatchEvidence(NavigationEvidence navigation, List<MembershipEvidence> memberships) {
        public BatchEvidence {
            memberships = List.copyOf(memberships);
        }
    }

    /**
     * Creates the canonical Category-owned Search evidence implementation.
     * <p>
     * <b>FIX-E1-F02:</b> The permits semaphore MUST be the same instance used by
     * CategoryLifecycleOperations to ensure shared owner admission.
     *
     * @param permits The shared admission semaphore (from CategoryLifecycleOperations)
     * @param authority The authorization provider
     * @param store The Category store for database access
     * @param reads The read transaction template
     */
    public ObserveSearchCategoryEvidence(Semaphore permits, Authority authority, Store store, TransactionOperations reads) {
        this.permits = Objects.requireNonNull(permits, "Shared permits required (FIX-E1-F02)");
        this.authority = Objects.requireNonNull(authority, "Authority required");
        this.store = Objects.requireNonNull(store, "Store required");
        this.reads = Objects.requireNonNull(reads, "Read transactions required");
    }

    @Override
    public Result observe(UUID categoryId, List<String> productIds, long deadlineNanos) {
        // Input validation
        if (categoryId == null || productIds == null || productIds.size() > MAX_PRODUCTS_PER_BATCH) {
            return new InvalidRequest();
        }
        if (!validUuid(categoryId)) {
            return new InvalidRequest();
        }
        for (String productId : productIds) {
            if (productId == null || !productId.matches("[A-Za-z0-9_-]{1,128}")) {
                return new InvalidRequest();
            }
        }
        if (new HashSet<>(productIds).size() != productIds.size()) {
            return new InvalidRequest();
        }

        // Cannot nest within an existing transaction
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return new Unavailable();
        }

        // Execute bounded by caller's deadline (FIX-E1-F01: no fresh 500ms allocation)
        var completion = new Completion();
        return bounded(deadline -> executeObservation(categoryId, productIds, deadline, completion),
                deadlineNanos, completion);
    }

    private Result executeObservation(UUID categoryId, List<String> productIds, long deadline, Completion completion) {
        var request = new BatchRequest(PRINCIPAL, TAXONOMY, Action.OBSERVE_BATCH, PURPOSE, categoryId, productIds);

        // Authorization check
        if (!request.equals(authority.authorizeBatch(request))) {
            return new Denied();
        }

        return read(deadline, completion, time -> {
            var evidence = store.batchForSearch(request, time);
            return validateAndTranslate(request, evidence);
        });
    }

    private Result validateAndTranslate(BatchRequest request, BatchEvidence evidence) {
        if (evidence == null || evidence.navigation() == null
                || !request.categoryId().equals(evidence.navigation().categoryId())
                || evidence.navigation().state() == null
                || evidence.memberships().size() != request.productIds().size()) {
            return new Unavailable();
        }

        // Validate navigation revision consistency
        var navigation = evidence.navigation();
        long expectedRevision = switch (navigation.state()) {
            case NOT_FOUND, NOT_ENABLED -> 0;
            case ENABLED -> 1;
            case WITHDRAWN -> 2;
        };
        if (navigation.revision() != expectedRevision) {
            return new Unavailable();
        }

        // Validate memberships
        for (int i = 0; i < request.productIds().size(); i++) {
            var item = evidence.memberships().get(i);
            if (!request.productIds().get(i).equals(item.productId()) || item.revision() < 0
                    || (item.categoryId() != null && (item.revision() == 0 || !validUuid(item.categoryId())))
                    || (navigation.state() == NavigationState.NOT_FOUND
                            && request.categoryId().equals(item.categoryId()))) {
                return new Unavailable();
            }
        }

        // Translate to API types
        var navigationState = switch (navigation.state()) {
            case NOT_FOUND -> SearchCategoryEvidence.NavigationState.NOT_FOUND;
            case NOT_ENABLED -> SearchCategoryEvidence.NavigationState.NOT_ENABLED;
            case ENABLED -> SearchCategoryEvidence.NavigationState.ENABLED;
            case WITHDRAWN -> SearchCategoryEvidence.NavigationState.WITHDRAWN;
        };
        var apiNavigation = new SearchCategoryEvidence.NavigationEvidence(
                navigation.categoryId(), navigationState, navigation.revision());

        var apiMemberships = new java.util.ArrayList<SearchCategoryEvidence.MembershipEvidence>(
                request.productIds().size());
        for (var membership : evidence.memberships()) {
            apiMemberships.add(new SearchCategoryEvidence.MembershipEvidence(
                    membership.productId(), membership.categoryId(), membership.revision()));
        }

        return new Batch(apiNavigation, apiMemberships);
    }

    private <T> T read(long deadline, Completion execution, LongFunction<T> query) {
        requireTime(deadline);
        var read = new Completion();
        try {
            T result = reads.execute(status -> {
                if (!status.isNewTransaction() || !TransactionSynchronizationManager.isActualTransactionActive()
                        || !TransactionSynchronizationManager.isSynchronizationActive()) {
                    throw new IllegalStateException("Category read requires a new owner transaction");
                }
                TransactionSynchronizationManager.registerSynchronization(read);
                read.entered = true;
                // FIX-E1-F01: Actual terminal JDBC deadline enforcement via SET statement_timeout
                store.budget(deadline);
                return query.apply(deadline);
            });
            if (read.status != TransactionSynchronization.STATUS_COMMITTED) {
                throw new IllegalStateException("Category read completion unavailable");
            }
            return result;
        } finally {
            // FIX-E1-F03: propagate cleanup uncertainty
            if (read.entered && read.status == TransactionSynchronization.STATUS_UNKNOWN) {
                execution.cleanupUnconfirmed = true;
            }
        }
    }

    /**
     * Bounded execution using caller's deadline (FIX-E1-F01).
     * <p>
     * Unlike CategoryLifecycleOperations.bounded(), this does NOT allocate a fresh 500ms budget.
     * It consumes only the remaining time from the caller's provided deadline.
     * <p>
     * <b>FIX-E1-F02:</b> Uses the shared permits semaphore, ensuring owner-level admission
     * is preserved across Category lifecycle and Search evidence operations.
     * <p>
     * <b>FIX-E1-F03:</b> Returns {@link CleanupUnconfirmed} when cleanup state is uncertain,
     * distinguishing it from ordinary {@link Unavailable}.
     */
    private Result bounded(LongFunction<Result> work, long callerDeadline, Completion completion) {
        // Compute remaining time from caller's deadline (FIX-E1-F01)
        long now = System.nanoTime();
        long remaining = callerDeadline - now;

        // If no time remaining, return unavailable immediately
        if (remaining <= TimeUnit.MILLISECONDS.toNanos(1)) {
            return new Unavailable();
        }

        // Reserve 50ms for cleanup and coordination
        long timeout = now + Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(500));
        long workDeadline = timeout - TimeUnit.MILLISECONDS.toNanos(50);

        // FIX-E1-F02: Use shared permits (no admission queue - tryAcquire, not acquire)
        if (!permits.tryAcquire()) {
            return new Unavailable();
        }

        var result = new AtomicReference<Result>();
        var worker = Thread.ofVirtual().unstarted(() -> {
            try {
                result.set(work.apply(workDeadline));
            } catch (CleanupUnconfirmed failure) {
                completion.cleanupUnconfirmed = true;
                result.set(completion.outcome(false));
            } catch (RuntimeException failure) {
                result.set(completion.outcome(false));
            }
        });

        try {
            worker.start();
        } catch (RuntimeException failure) {
            permits.release();
            return new Unavailable();
        }

        try {
            long waitRemaining = timeout - System.nanoTime();
            if (waitRemaining > 0 && worker.join(java.time.Duration.ofNanos(waitRemaining))) {
                releaseAfterTermination(completion);
                if (timeout - System.nanoTime() <= 0) {
                    return completion.outcome(false);
                }
                return Objects.requireNonNullElseGet(result.get(), Unavailable::new);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }

        // Sample liveness before interrupting. The caller cannot assume cancellation completes cleanup.
        boolean active = worker.isAlive();
        worker.interrupt();

        // Observer for permit release after cancellation (FIX-E1-F02: quarantine on uncertain cleanup)
        Thread.ofVirtual().start(() -> {
            try {
                worker.join();
                releaseAfterTermination(completion);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });

        return completion.outcome(active);
    }

    /**
     * Releases permit only after confirmed cleanup (FIX-E1-F02, FIX-E1-F03).
     * <p>
     * Permit is NOT released if:
     * <ul>
     *   <li>cleanupUnconfirmed is true after worker termination</li>
     *   <li>Transaction was entered but status is unknown (unresolved transaction)</li>
     * </ul>
     * This ensures admission quarantine for uncertain cleanup.
     */
    private void releaseAfterTermination(Completion completion) {
        if (!completion.cleanupUnconfirmed) {
            permits.release();
        }
    }

    private static void requireTime(long deadline) {
        if (TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()) < 1
                || Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("Category work budget exhausted");
        }
    }

    private static boolean validUuid(UUID id) {
        return id == null || (id.version() == 4 && id.variant() == 2);
    }

    /** Runtime exception for cleanup uncertainty propagation (FIX-E1-F03). */
    public static final class CleanupUnconfirmed extends RuntimeException {}

    private static final class Completion implements TransactionSynchronization {
        private volatile boolean entered;
        private volatile boolean cleanupUnconfirmed;
        private volatile int status = STATUS_UNKNOWN;

        @Override
        public void afterCompletion(int state) {
            status = state;
        }

        /**
         * Outcome based on completion state (FIX-E1-F03).
         * <p>
         * Returns {@link CleanupUnconfirmed} when cleanup state is uncertain,
         * rather than ordinary {@link Unavailable}.
         */
        Result outcome(boolean active) {
            if (active || cleanupUnconfirmed) {
                return new SearchCategoryEvidence.CleanupUnconfirmed();
            }
            return new Unavailable();
        }
    }
}
