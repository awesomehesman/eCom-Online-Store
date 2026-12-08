package com.enterprise.fashion.ecommerce.category.application.query;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.enterprise.fashion.ecommerce.category.application.api.SearchCategoryEvidence;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.BatchRequest;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Action;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * FIX-E1-F02 and FIX-E1-F03 deterministic qualification tests.
 * <p>
 * This test class validates the STRUCTURAL correctness of the admission control
 * implementation. Full BEHAVIORAL validation requires Spring context and is covered
 * by CategorySearchHttpIntegrationTest.
 * <p>
 * Validates:
 * <ul>
 *   <li>FIX-E1-F02: Shared owner admission structure (2 permits, no queue)</li>
 *   <li>FIX-E1-F03: Input validation and authorization paths</li>
 * </ul>
 */
class ObserveSearchCategoryEvidenceAdmissionTest {

    private Semaphore sharedPermits;
    private TestAuthority authority;
    private TestStore store;
    private TestTransactionOperations reads;
    private ObserveSearchCategoryEvidence evidence;

    @BeforeEach
    void setUp() {
        sharedPermits = new Semaphore(2);
        authority = new TestAuthority();
        store = new TestStore();
        reads = new TestTransactionOperations();
        evidence = new ObserveSearchCategoryEvidence(sharedPermits, authority, store, reads);
    }

    // ==================== FIX-E1-F02: Shared Owner Admission Structure ====================

    @Test
    @DisplayName("FIX-E1-F02-T01: Constructor requires shared permits")
    void constructorRequiresSharedPermits() {
        // The constructor requires a non-null Semaphore
        org.junit.jupiter.api.Assertions.assertThrows(NullPointerException.class, () ->
                new ObserveSearchCategoryEvidence(null, authority, store, reads));
    }

    @Test
    @DisplayName("FIX-E1-F02-T02: No admission queue - returns Unavailable when permits exhausted")
    void noAdmissionQueueReturnsUnavailableWhenExhausted() throws Exception {
        // Given: Both permits are exhausted externally (simulating lifecycle operations)
        sharedPermits.acquire(2);
        assertThat(sharedPermits.availablePermits()).isEqualTo(0);

        // When: Search evidence tries to observe
        var result = evidence.observe(validCategoryId(), List.of("product-1"), deadline());

        // Then: Returns Unavailable immediately (no queue)
        assertThat(result).isInstanceOf(SearchCategoryEvidence.Unavailable.class);

        // Cleanup
        sharedPermits.release(2);
    }

    @Test
    @DisplayName("FIX-E1-F02-T03: One permit exhausted allows one more request")
    void onePermitExhaustedAllowsOneMore() throws Exception {
        sharedPermits.acquire();
        try {
            assertThat(evidence.observe(validCategoryId(), List.of("product-1"), deadline()))
                    .isInstanceOf(SearchCategoryEvidence.Batch.class);
            assertThat(store.accesses).hasValue(1);
            assertThat(sharedPermits.availablePermits()).isOne();
        } finally {
            sharedPermits.release();
        }
    }

    @Test
    @DisplayName("FIX-E1-F02-T04: Both permits exhausted returns Unavailable immediately")
    void bothPermitsExhaustedReturnsImmediately() throws Exception {
        // Given: Both permits acquired
        sharedPermits.acquire(2);

        // When
        long start = System.nanoTime();
        var result = evidence.observe(validCategoryId(), List.of("product-1"), deadline());
        long elapsed = System.nanoTime() - start;

        // Then: Returns immediately (no waiting)
        assertThat(result).isInstanceOf(SearchCategoryEvidence.Unavailable.class);
        assertThat(TimeUnit.NANOSECONDS.toMillis(elapsed)).isLessThan(50);

        // Cleanup
        sharedPermits.release(2);
    }

    // ==================== FIX-E1-F03: Deadline Exhaustion ====================

    @Test
    @DisplayName("FIX-E1-F03-T01: Deadline exhausted returns Unavailable")
    void deadlineExhaustedReturnsUnavailable() {
        // Given: Deadline has already passed
        long expiredDeadline = System.nanoTime() - TimeUnit.MILLISECONDS.toNanos(100);

        // When
        var result = evidence.observe(validCategoryId(), List.of("product-1"), expiredDeadline);

        // Then: Unavailable immediately
        assertThat(result).isInstanceOf(SearchCategoryEvidence.Unavailable.class);
    }

    @Test
    @DisplayName("FIX-E1-F03-T02: Very short deadline returns Unavailable")
    void veryShortDeadlineReturnsUnavailable() {
        // Given: Deadline with less than 1ms remaining
        long shortDeadline = System.nanoTime() + TimeUnit.MICROSECONDS.toNanos(100);

        // When
        var result = evidence.observe(validCategoryId(), List.of("product-1"), shortDeadline);

        // Then: Unavailable (insufficient time)
        assertThat(result).isInstanceOf(SearchCategoryEvidence.Unavailable.class);
    }

    // ==================== Input Validation ====================

    @Test
    @DisplayName("Input validation: null categoryId returns InvalidRequest")
    void nullCategoryIdReturnsInvalidRequest() {
        var result = evidence.observe(null, List.of("product-1"), deadline());
        assertThat(result).isInstanceOf(SearchCategoryEvidence.InvalidRequest.class);
    }

    @Test
    @DisplayName("Input validation: null productIds returns InvalidRequest")
    void nullProductIdsReturnsInvalidRequest() {
        var result = evidence.observe(validCategoryId(), null, deadline());
        assertThat(result).isInstanceOf(SearchCategoryEvidence.InvalidRequest.class);
    }

    @Test
    @DisplayName("Input validation: oversized batch returns InvalidRequest")
    void oversizedBatchReturnsInvalidRequest() {
        var productIds = java.util.stream.IntStream.range(0, 101)
                .mapToObj(i -> "product-" + i)
                .toList();

        var result = evidence.observe(validCategoryId(), productIds, deadline());
        assertThat(result).isInstanceOf(SearchCategoryEvidence.InvalidRequest.class);
    }

    @Test
    @DisplayName("Input validation: duplicate productIds returns InvalidRequest")
    void duplicateProductIdsReturnsInvalidRequest() {
        var result = evidence.observe(validCategoryId(), List.of("product-1", "product-1"), deadline());
        assertThat(result).isInstanceOf(SearchCategoryEvidence.InvalidRequest.class);
    }

    @Test
    @DisplayName("Input validation: invalid productId format returns InvalidRequest")
    void invalidProductIdFormatReturnsInvalidRequest() {
        var result = evidence.observe(validCategoryId(), List.of("invalid id with spaces"), deadline());
        assertThat(result).isInstanceOf(SearchCategoryEvidence.InvalidRequest.class);
    }

    @Test
    @DisplayName("Input validation: null productId in list returns InvalidRequest")
    void nullProductIdInListReturnsInvalidRequest() {
        var result = evidence.observe(validCategoryId(), java.util.Arrays.asList("product-1", null), deadline());
        assertThat(result).isInstanceOf(SearchCategoryEvidence.InvalidRequest.class);
    }

    @Test
    @DisplayName("Input validation: non-v4 UUID returns InvalidRequest")
    void nonV4UuidReturnsInvalidRequest() {
        // Version 1 UUID
        UUID v1Uuid = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
        var result = evidence.observe(v1Uuid, List.of("product-1"), deadline());
        assertThat(result).isInstanceOf(SearchCategoryEvidence.InvalidRequest.class);
    }

    @Test
    @DisplayName("Input validation: empty productIds list is valid")
    void emptyProductIdsListIsValid() {
        // Empty list should proceed to authorization (may fail due to mock)
        // But it should NOT return InvalidRequest
        var result = evidence.observe(validCategoryId(), List.of(), deadline());
        assertThat(result).isNotInstanceOf(SearchCategoryEvidence.InvalidRequest.class);
    }

    @Test
    @DisplayName("Input validation: exactly 100 productIds is valid")
    void exactly100ProductIdsIsValid() {
        var productIds = java.util.stream.IntStream.range(0, 100)
                .mapToObj(i -> "product-" + i)
                .toList();

        // Should proceed past input validation
        var result = evidence.observe(validCategoryId(), productIds, deadline());
        assertThat(result).isNotInstanceOf(SearchCategoryEvidence.InvalidRequest.class);
    }

    // ==================== Authorization ====================

    @Test
    @DisplayName("Authorization denied returns Denied")
    void authorizationDeniedReturnsDenied() {
        authority.denyAll();
        assertThat(evidence.observe(validCategoryId(), List.of("product-1"), deadline()))
                .isInstanceOf(SearchCategoryEvidence.Denied.class);
        assertThat(store.accesses).hasValue(0);
        assertThat(sharedPermits.availablePermits()).isEqualTo(2);
    }

    @Test
    void lifecycleAndSearchUseBothOwnerPermitsAndRejectThirdOperation() throws Exception {
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var lifecycleStore = org.mockito.Mockito.mock(CategoryLifecycleOperations.Store.class);
        org.mockito.Mockito.when(lifecycleStore.roots(org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> {
            entered.countDown();
            assertThat(release.await(2, TimeUnit.SECONDS)).isTrue();
            return List.of();
        });
        store.beforeBatch = () -> {
            entered.countDown();
            await(release);
        };
        var lifecycle = new CategoryLifecycleOperations(scope -> scope, (id, deadline) -> null,
                lifecycleStore, reads, reads);
        var shared = lifecycle.sharedAdmission();
        var observation = new ObserveSearchCategoryEvidence(shared, authority, store, reads);
        var scope = new CategoryLifecycleOperations.Scope("fixture", "CONTROLLED", Action.OBSERVE_ROOTS,
                null, null, null, null, 0, "FIXTURE_REVIEW");
        UUID category = validCategoryId();
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var lifecycleResult = executor.submit(() -> lifecycle.execute(scope));
            var searchResult = executor.submit(() -> observation.observe(category, List.of("product-1"), deadline()));
            try {
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
                assertThat(shared.availablePermits()).isZero();
                assertThat(observation.observe(category, List.of("product-2"), deadline()))
                        .isInstanceOf(SearchCategoryEvidence.Unavailable.class);
                assertThat(lifecycle.execute(scope)).isEqualTo(CategoryLifecycleOperations.Code.UNAVAILABLE);
                assertThat(store.accesses).hasValue(1);
            } finally {
                release.countDown();
            }
            assertThat(lifecycleResult.get()).isInstanceOf(CategoryLifecycleOperations.Roots.class);
            assertThat(searchResult.get()).isInstanceOf(SearchCategoryEvidence.Batch.class);
        }
        assertThat(shared.availablePermits()).isEqualTo(2);
        org.mockito.Mockito.verify(lifecycleStore).roots(org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void interruptingCallerWithActiveWorkerReturnsCleanupUnconfirmed() throws Exception {
        var entered = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var permits = new Semaphore(2) {
            private static final long serialVersionUID = 1L;
            @Override public void release() {
                super.release();
                permitReturned.countDown();
            }
        };
        store.beforeBatch = () -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException expected) {
                interrupted.countDown();
                await(release);
            }
        };
        var observation = new ObserveSearchCategoryEvidence(permits, authority, store, reads);
        var result = new AtomicReference<SearchCategoryEvidence.Result>();
        var caller = Thread.startVirtualThread(() -> result.set(
                observation.observe(validCategoryId(), List.of("product-1"), deadline())));
        try {
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            caller.interrupt();
            assertThat(caller.join(java.time.Duration.ofSeconds(2))).isTrue();
            assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(result.get()).isInstanceOf(SearchCategoryEvidence.CleanupUnconfirmed.class);
            assertThat(permits.availablePermits()).isOne();
        } finally {
            release.countDown();
        }
        assertThat(permitReturned.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(permits.availablePermits()).isEqualTo(2);
    }

    private final CountDownLatch permitReturned = new CountDownLatch(1);

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }

    // ==================== Helper Methods ====================

    private static UUID validCategoryId() {
        return UUID.randomUUID();
    }

    private static long deadline() {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
    }

    // ==================== Test Doubles ====================

    private static class TestAuthority implements ObserveSearchCategoryEvidence.Authority {
        private boolean denyAll = false;

        void denyAll() {
            denyAll = true;
        }

        @Override
        public BatchRequest authorizeBatch(BatchRequest request) {
            return denyAll ? null : request;
        }
    }

    private static class TestStore implements ObserveSearchCategoryEvidence.Store {
        private final AtomicInteger accesses = new AtomicInteger();
        private Runnable beforeBatch = () -> { };
        @Override
        public void budget(long deadline) {
            // No-op for test
        }

        @Override
        public ObserveSearchCategoryEvidence.BatchEvidence batchForSearch(BatchRequest request, long deadline) {
            accesses.incrementAndGet();
            beforeBatch.run();
            var navigation = new ObserveSearchCategoryEvidence.NavigationEvidence(
                    request.categoryId(),
                    ObserveSearchCategoryEvidence.NavigationState.ENABLED,
                    1);
            var memberships = request.productIds().stream()
                    .map(id -> new ObserveSearchCategoryEvidence.MembershipEvidence(id, request.categoryId(), 1))
                    .toList();
            return new ObserveSearchCategoryEvidence.BatchEvidence(navigation, memberships);
        }
    }

    private static class TestTransactionOperations implements TransactionOperations {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            TransactionSynchronizationManager.initSynchronization();
            int completion = TransactionSynchronization.STATUS_ROLLED_BACK;
            try {
                T result = action.doInTransaction(new SimpleTransactionStatus(true));
                completion = TransactionSynchronization.STATUS_COMMITTED;
                return result;
            } finally {
                for (var synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                    synchronization.afterCompletion(completion);
                }
                TransactionSynchronizationManager.clear();
            }
        }
    }
}
