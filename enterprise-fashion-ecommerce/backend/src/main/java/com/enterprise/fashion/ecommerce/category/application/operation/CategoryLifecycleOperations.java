package com.enterprise.fashion.ecommerce.category.application.operation;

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

/** Isolated owner operations. No component registration or operational authority is supplied. */
public final class CategoryLifecycleOperations {
    public enum Action {
        ASSIGN, RECLASSIFY, UNCLASSIFY, ENABLE, WITHDRAW, OBSERVE_MEMBERSHIP, OBSERVE_ROOTS, OBSERVE_BATCH
    }

    public enum Code implements Outcome {
        INVALID_INPUT, DENIED, NOT_FOUND, INELIGIBLE, CONFLICT, UNAVAILABLE, UNCERTAIN,
        ASSIGNED, RECLASSIFIED, UNCLASSIFIED, ENABLED, WITHDRAWN
    }

    public sealed interface Outcome permits Code, Receipt, Membership, Roots, BatchEvidence {}
    public record Receipt(UUID operationId, Code outcome, long revision) implements Outcome {}
    public record Membership(UUID categoryId, long revision) implements Outcome {}
    public record Root(UUID id, String label, long revision) {}
    public record Roots(List<Root> items) implements Outcome {
        public Roots {
            items = List.copyOf(items);
        }
    }

    public enum NavigationState { NOT_FOUND, NOT_ENABLED, ENABLED, WITHDRAWN }
    public record NavigationEvidence(UUID categoryId, NavigationState state, long revision) {}
    public record MembershipEvidence(String productId, UUID categoryId, long revision) {}
    public record BatchRequest(String principal, String taxonomy, Action action, String purpose,
                               UUID categoryId, List<String> productIds) {
        public BatchRequest {
            if (productIds != null) {
                productIds = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(productIds));
            }
        }
    }
    public record BatchEvidence(NavigationEvidence navigation, List<MembershipEvidence> memberships) implements Outcome {
        public BatchEvidence {
            memberships = List.copyOf(memberships);
        }
    }

    /** The principal comes from the isolated composition, outside command data. */
    public record Scope(String principal, String taxonomy, Action action, String productId, UUID source,
                        UUID target, UUID operation, long expectedRevision, String purpose) {}
    public interface Authority {
        Scope authorize(Scope request);

        default BatchRequest authorizeBatch(BatchRequest request) {
            return null;
        }
    }

    public enum ProductStatus { PRESENT, NOT_FOUND, DENIED, UNAVAILABLE }
    public enum ProductLifecycle { DRAFT, PUBLISHED, ARCHIVED }
    public record ProductEvidence(ProductStatus status, String productId, ProductLifecycle lifecycle, String revision) {
        boolean matches(String expectedId) {
            if (status == null || !Objects.equals(productId, expectedId)) return false;
            return status == ProductStatus.PRESENT
                    ? lifecycle != null && revision != null && revision.matches("v1_[0-9a-f]{64}")
                    : lifecycle == null && revision == null;
        }
    }

    public static final class InvalidCommittedEvidence extends RuntimeException {}

    public static final class CleanupUnconfirmed extends RuntimeException {}

    public interface ProductReference {
        ProductEvidence observe(String exactProduct, long workDeadline);
    }

    public interface Store {
        void budget(long deadline);
        void lock(long deadline);
        Stored find(UUID operation, long deadline);
        Membership membership(String productId, long deadline);
        long navigation(UUID category, long deadline);
        boolean rootExists(UUID id, long deadline);
        List<Root> roots(long deadline);
        BatchEvidence batch(BatchRequest request, long deadline);
        void append(Scope scope, Receipt receipt, ProductEvidence product, long deadline);
    }

    public record Stored(Scope scope, Receipt receipt) {}

    private final Authority authority;
    private final ProductReference products;
    private final Store store;
    private final TransactionOperations reads;
    private final TransactionOperations writes;

    /**
     * Shared admission permits (FIX-E1-F02).
     * <p>
     * This semaphore is shared with Search evidence observations via {@link #sharedAdmission()}.
     * The two-permit limit is enforced across:
     * <ul>
     *   <li>Category lifecycle mutations (ASSIGN, RECLASSIFY, UNCLASSIFY, ENABLE, WITHDRAW)</li>
     *   <li>Category lifecycle observations (OBSERVE_MEMBERSHIP, OBSERVE_ROOTS, OBSERVE_BATCH)</li>
     *   <li>Search Category evidence observations via ObserveSearchCategoryEvidence</li>
     * </ul>
     * <p>
     * Properties:
     * <ul>
     *   <li>Two permits total</li>
     *   <li>No admission queue (tryAcquire, not acquire)</li>
     *   <li>Actual cleanup confirmation before permit release</li>
     *   <li>Unconfirmed cleanup quarantine (permit retained indefinitely)</li>
     * </ul>
     */
    private final Semaphore permits = new Semaphore(2);

    public CategoryLifecycleOperations(Authority authority, ProductReference products, Store store,
                                       TransactionOperations reads, TransactionOperations writes) {
        this.authority = Objects.requireNonNull(authority);
        this.products = Objects.requireNonNull(products);
        this.store = Objects.requireNonNull(store);
        this.reads = Objects.requireNonNull(reads);
        this.writes = Objects.requireNonNull(writes);
    }

    /**
     * Returns the shared admission semaphore for Search evidence observations (FIX-E1-F02).
     * <p>
     * ObserveSearchCategoryEvidence MUST use this semaphore to ensure the governed Category
     * admission boundary is enforced across applicable Category lifecycle and Search evidence
     * operations.
     *
     * @return The shared admission semaphore
     */
    public Semaphore sharedAdmission() {
        return permits;
    }

    public Outcome execute(Scope request) {
        if (!valid(request)) return Code.INVALID_INPUT;
        if (request.principal() == null || request.principal().isBlank()
                || !"CONTROLLED".equals(request.taxonomy())) return Code.DENIED;
        if (TransactionSynchronizationManager.isActualTransactionActive()) return Code.UNAVAILABLE;
        var completion = new Completion();
        return bounded(deadline -> executeAuthorized(request, deadline, completion), completion);
    }

    /** Reads Category facts only. Negative membership does not attest Product existence. */
    public Outcome observeBatch(BatchRequest request) {
        if (request == null || request.action() != Action.OBSERVE_BATCH || request.categoryId() == null
                || !validUuid(request.categoryId()) || request.purpose() == null
                || !request.purpose().matches("[A-Z_]{1,48}") || request.productIds() == null
                || request.productIds().size() > 100
                || request.productIds().stream().anyMatch(id -> id == null || !id.matches("[A-Za-z0-9_-]{1,128}"))
                || new HashSet<>(request.productIds()).size() != request.productIds().size()) return Code.INVALID_INPUT;
        if (request.principal() == null || request.principal().isBlank()
                || !"CONTROLLED".equals(request.taxonomy())) return Code.DENIED;
        if (TransactionSynchronizationManager.isActualTransactionActive()) return Code.UNAVAILABLE;
        var completion = new Completion();
        return bounded(deadline -> {
            if (!request.equals(authority.authorizeBatch(request))) return Code.DENIED;
            return read(deadline, completion, time -> validateBatch(request, store.batch(request, time)));
        }, completion);
    }

    private static Outcome validateBatch(BatchRequest request, BatchEvidence batch) {
        if (batch == null || batch.navigation() == null || !request.categoryId().equals(batch.navigation().categoryId())
                || batch.navigation().state() == null || batch.memberships().size() != request.productIds().size()) {
            return Code.UNAVAILABLE;
        }
        var navigation = batch.navigation();
        long expected = switch (navigation.state()) {
            case NOT_FOUND, NOT_ENABLED -> 0;
            case ENABLED -> 1;
            case WITHDRAWN -> 2;
        };
        if (navigation.revision() != expected) return Code.UNAVAILABLE;
        for (int i = 0; i < request.productIds().size(); i++) {
            var item = batch.memberships().get(i);
            if (!request.productIds().get(i).equals(item.productId()) || item.revision() < 0
                    || (item.categoryId() != null && (item.revision() == 0 || !validUuid(item.categoryId())))
                    || (navigation.state() == NavigationState.NOT_FOUND && request.categoryId().equals(item.categoryId()))) {
                return Code.UNAVAILABLE;
            }
        }
        return batch;
    }

    /** Observe the exact original operation after an uncertain attempt, without creating an effect. */
    public Outcome reconcile(Scope original) {
        if (!valid(original) || original.operation() == null) return Code.INVALID_INPUT;
        if (original.principal() == null || original.principal().isBlank()
                || !"CONTROLLED".equals(original.taxonomy())) return Code.DENIED;
        if (TransactionSynchronizationManager.isActualTransactionActive()) return Code.UNCERTAIN;
        var completion = new Completion();
        completion.recovery = true;
        return bounded(deadline -> {
            if (!original.equals(authority.authorize(original))) return Code.DENIED;
            return transaction(writes, deadline, completion, time -> {
                // Wait for the original writer before adjudicating its absence.
                store.lock(time);
                Stored prior = store.find(original.operation(), time);
                // Absence alone cannot establish whether a caller's original writer entered.
                return prior == null ? Code.UNCERTAIN : replay(original, prior);
            });
        }, completion);
    }

    private Outcome executeAuthorized(Scope scope, long deadline, Completion completion) {
        if (!scope.equals(authority.authorize(scope))) return Code.DENIED;
        if (scope.action() == Action.OBSERVE_ROOTS) {
            return read(deadline, completion, time -> {
                var roots = store.roots(time);
                return roots.size() <= 100 ? new Roots(roots) : Code.UNAVAILABLE;
            });
        }
        if (scope.operation() != null) {
            Stored prior = read(deadline, completion, time -> store.find(scope.operation(), time));
            if (prior != null) return replay(scope, prior);
        }

        ProductEvidence evidence = scope.productId() == null ? null : products.observe(scope.productId(), deadline);
        if (scope.productId() != null && (evidence == null || !evidence.matches(scope.productId())
                || evidence.status() == ProductStatus.UNAVAILABLE)) return Code.UNAVAILABLE;
        if (evidence != null && evidence.status() == ProductStatus.DENIED) return Code.DENIED;

        if (scope.action() == Action.OBSERVE_MEMBERSHIP) {
            if (evidence.status() == ProductStatus.NOT_FOUND) return Code.NOT_FOUND;
            if (evidence.lifecycle() == ProductLifecycle.ARCHIVED) return Code.INELIGIBLE;
            return read(deadline, completion, time -> store.membership(scope.productId(), time));
        }

        return transaction(writes, deadline, completion, time -> {
            store.lock(time);
            return decide(scope, evidence, time, completion);
        });
    }

    private Outcome transaction(TransactionOperations operations, long deadline, Completion completion,
                                LongFunction<Outcome> work) {
        requireTime(deadline);
        try {
            operations.execute(status -> {
                if (!status.isNewTransaction() || !TransactionSynchronizationManager.isSynchronizationActive()
                        || !TransactionSynchronizationManager.isActualTransactionActive()) {
                    throw new IllegalStateException("Category write requires a new owner transaction");
                }
                requireTime(deadline);
                TransactionSynchronizationManager.registerSynchronization(completion);
                completion.entered = true;
                try {
                    completion.result = work.apply(deadline);
                    return null;
                } catch (InvalidCommittedEvidence invalid) {
                    completion.invalidEvidence = true;
                    throw invalid;
                }
            });
        } catch (RuntimeException failure) {
            // Transaction manager completion, rather than exception type, determines write outcome.
        }
        return completion.outcome();
    }

    private Outcome decide(Scope scope, ProductEvidence evidence, long deadline, Completion completion) {
        Stored prior = store.find(scope.operation(), deadline);
        if (prior != null) return replay(scope, prior);
        if (scope.target() != null && !store.rootExists(scope.target(), deadline)) return Code.NOT_FOUND;
        if (scope.productId() != null) {
            if (scope.action() != Action.UNCLASSIFY) {
                if (evidence.status() == ProductStatus.NOT_FOUND) return Code.NOT_FOUND;
                if (evidence.lifecycle() == ProductLifecycle.ARCHIVED) return Code.INELIGIBLE;
            }
            Membership current = store.membership(scope.productId(), deadline);
            if (current.revision() != scope.expectedRevision()
                    || !Objects.equals(current.categoryId(), scope.source())) return Code.CONFLICT;
        } else {
            long revision = store.navigation(scope.target(), deadline);
            int required = scope.action() == Action.ENABLE ? 0 : 1;
            if (revision != scope.expectedRevision() || revision != required) return Code.CONFLICT;
        }

        var receipt = new Receipt(scope.operation(), success(scope.action()), scope.expectedRevision() + 1);
        requireTime(deadline);
        completion.beginEffect(deadline);
        store.append(scope, receipt, evidence, deadline);
        return receipt;
    }

    public static Code success(Action action) {
        return switch (action) {
            case ASSIGN -> Code.ASSIGNED;
            case RECLASSIFY -> Code.RECLASSIFIED;
            case UNCLASSIFY -> Code.UNCLASSIFIED;
            case ENABLE -> Code.ENABLED;
            case WITHDRAW -> Code.WITHDRAWN;
            default -> throw new IllegalArgumentException("Not a Category mutation");
        };
    }

    private static Outcome replay(Scope scope, Stored previous) {
        return scope.equals(previous.scope()) ? previous.receipt() : Code.CONFLICT;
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
                store.budget(deadline);
                return query.apply(deadline);
            });
            if (read.status != TransactionSynchronization.STATUS_COMMITTED) {
                throw new IllegalStateException("Category read completion unavailable");
            }
            return result;
        } finally {
            if (read.entered && read.status == TransactionSynchronization.STATUS_UNKNOWN) execution.cleanupUnconfirmed = true;
        }
    }

    private Outcome bounded(LongFunction<Outcome> work, Completion completion) {
        long start = System.nanoTime();
        long timeout = start + TimeUnit.MILLISECONDS.toNanos(500);
        long deadline = start + TimeUnit.MILLISECONDS.toNanos(450);
        if (!permits.tryAcquire()) return completion.outcome();
        var result = new AtomicReference<Outcome>();
        var worker = Thread.ofVirtual().unstarted(() -> {
            try {
                result.set(work.apply(deadline));
            } catch (CleanupUnconfirmed failure) {
                completion.cleanupUnconfirmed = true;
                result.set(completion.outcome());
            } catch (RuntimeException failure) {
                result.set(completion.outcome());
            }
        });
        try {
            worker.start();
        } catch (RuntimeException failure) {
            permits.release();
            return Code.UNAVAILABLE;
        }
        try {
            long remaining = timeout - System.nanoTime();
            if (remaining > 0 && worker.join(java.time.Duration.ofNanos(remaining))) {
                releaseAfterTermination(completion);
                if (timeout - System.nanoTime() <= 0) return completion.outcome();
                return Objects.requireNonNullElse(result.get(), Code.UNAVAILABLE);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        completion.cancel();
        worker.interrupt();
        // This observer does not execute business work and is bounded by the same two permits.
        Thread.ofVirtual().start(() -> {
            try {
                worker.join();
                releaseAfterTermination(completion);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        return completion.outcome();
    }

    private void releaseAfterTermination(Completion completion) {
        if (!completion.cleanupUnconfirmed
                && (!completion.entered || completion.status != TransactionSynchronization.STATUS_UNKNOWN)) permits.release();
    }

    private static void requireTime(long deadline) {
        if (TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()) < 1
                || Thread.currentThread().isInterrupted()) throw new IllegalStateException("Category work budget exhausted");
    }

    private static boolean valid(Scope scope) {
        if (scope == null || scope.action() == null || scope.expectedRevision() < 0
                || scope.expectedRevision() == Long.MAX_VALUE) return false;
        if (!validUuid(scope.source()) || !validUuid(scope.target()) || !validUuid(scope.operation())) return false;
        boolean product = scope.productId() != null && scope.productId().matches("[A-Za-z0-9_-]{1,128}");
        if (scope.operation() == null) {
            return scope.expectedRevision() == 0 && scope.source() == null && scope.target() == null
                    && scope.purpose() != null && scope.purpose().matches("[A-Z_]{1,48}")
                    && (scope.action() == Action.OBSERVE_MEMBERSHIP && product
                    || scope.action() == Action.OBSERVE_ROOTS && scope.productId() == null);
        }
        if (scope.purpose() != null) return false;
        return switch (scope.action()) {
            case ASSIGN -> product && scope.source() == null && scope.target() != null;
            case RECLASSIFY -> product && scope.source() != null && scope.target() != null
                    && !scope.source().equals(scope.target());
            case UNCLASSIFY -> product && scope.source() != null && scope.target() == null;
            case ENABLE, WITHDRAW -> scope.productId() == null && scope.source() == null && scope.target() != null;
            default -> false;
        };
    }

    private static boolean validUuid(UUID id) {
        return id == null || id.version() == 4 && id.variant() == 2;
    }

    private static final class Completion implements TransactionSynchronization {
        private volatile boolean effectPossible;
        private volatile boolean entered;
        private boolean cleanupUnconfirmed;
        private boolean recovery;
        private volatile boolean invalidEvidence;
        private boolean cancelled;

        synchronized void beginEffect(long deadline) {
            requireTime(deadline);
            if (cancelled) throw new IllegalStateException("Category execution cancelled");
            effectPossible = true;
        }

        synchronized void cancel() {
            cancelled = true;
        }
        private volatile int status = STATUS_UNKNOWN;
        private volatile Outcome result;

        @Override
        public void afterCompletion(int state) {
            status = state;
        }

        Outcome outcome() {
            if (invalidEvidence) return Code.UNAVAILABLE;
            if (status == STATUS_COMMITTED && result != null) return result;
            if (status == STATUS_ROLLED_BACK && !recovery) return Code.UNAVAILABLE;
            return effectPossible || recovery ? Code.UNCERTAIN : Code.UNAVAILABLE;
        }
    }
}
