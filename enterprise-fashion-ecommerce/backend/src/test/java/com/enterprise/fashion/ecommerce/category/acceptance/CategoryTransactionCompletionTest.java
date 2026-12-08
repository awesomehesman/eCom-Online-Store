package com.enterprise.fashion.ecommerce.category.acceptance;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntFunction;
import javax.sql.DataSource;

import com.enterprise.fashion.ecommerce.category.adapter.out.persistence.PostgresCategoryPersistenceAdapter;
import com.enterprise.fashion.ecommerce.category.application.operation.CreateCategory;
import com.enterprise.fashion.ecommerce.category.application.operation.CreateCategory.CreateCategoryRequest;
import com.enterprise.fashion.ecommerce.category.application.operation.CreateCategoryOutcome;
import com.enterprise.fashion.ecommerce.category.application.operation.ObserveCategoryOutcome;
import com.enterprise.fashion.ecommerce.category.application.operation.ObserveCategoryReference;
import com.enterprise.fashion.ecommerce.category.application.operation.ObserveCategoryReference.ObserveCategoryRequest;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryPersistencePort.CategoryCreateResult;
import com.enterprise.fashion.ecommerce.category.domain.model.Category;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLabel;
import com.enterprise.fashion.ecommerce.category.qualification.TestCategoryAuthorizationAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * F08/F09 Acceptance Tests: Transaction Completion and Concurrent Operation Adjudication.
 *
 * <p>Tests scenarios A through L as specified in CAT-C-CLOSE-01:
 * <ul>
 *   <li>A. Failure before transaction entry</li>
 *   <li>B. Failure after Category insertion and before audit insertion</li>
 *   <li>C. Confirmed rollback with independent counts for all three tables</li>
 *   <li>D. Reuse of the semantic key following the confirmed rollback</li>
 *   <li>E. Actual PostgreSQL commit followed by lost acknowledgement</li>
 *   <li>F. UNCERTAIN returned for E</li>
 *   <li>G. Authorized observation of committed facts following E</li>
 *   <li>H. Freshly authorized exact original operation replay following E</li>
 *   <li>I. Exactly one Category, operation receipt and audit record after recovery</li>
 *   <li>J. Unresolved rollback returns UNCERTAIN</li>
 *   <li>K. Coordinated concurrent exact replays converge on CREATED with one effect</li>
 *   <li>L. Concurrent conflicting operations cannot produce duplicate effects</li>
 * </ul>
 */
@Tag("integration")
@SpringBootTest
@Testcontainers
class CategoryTransactionCompletionTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private PostgresCategoryPersistenceAdapter persistence;
    private TestCategoryAuthorizationAdapter authorization;
    private CreateCategory createCategory;
    private ObserveCategoryReference observeCategory;
    private TransactionTemplate writes;
    private TransactionTemplate reads;

    private static final String PRINCIPAL = "test-principal";

    @BeforeEach
    void setUp() {
        persistence = new PostgresCategoryPersistenceAdapter(jdbc);
        authorization = TestCategoryAuthorizationAdapter.grantAll(PRINCIPAL);

        writes = new TransactionTemplate(transactionManager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        writes.setReadOnly(false);

        reads = new TransactionTemplate(transactionManager);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(false);

        createCategory = new CreateCategory(authorization, persistence, writes, reads);
        observeCategory = new ObserveCategoryReference(authorization, persistence, reads);
    }

    @Nested
    @DisplayName("Scenario A: Failure before transaction entry")
    class ScenarioA_FailureBeforeTransactionEntry {

        @Test
        @DisplayName("A.1: Authorization denial before transaction returns DENIED with no mutation")
        void authorizationDenialBeforeTransactionReturnsDenied() {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Scenario A Test");

            // Configure failure injection - authorization will deny
            authorization.failNextCreate();

            // Counts before
            long catCountBefore = countCategories();
            long opCountBefore = countOperations();
            long auditCountBefore = countAudits();

            CreateCategoryOutcome outcome = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, label));

            // F09: Failure before transaction entry -> DENIED
            assertThat(outcome).isInstanceOf(CreateCategoryOutcome.Denied.class);

            // Verify no mutation occurred
            assertThat(countCategories()).isEqualTo(catCountBefore);
            assertThat(countOperations()).isEqualTo(opCountBefore);
            assertThat(countAudits()).isEqualTo(auditCountBefore);
        }

        @Test
        @DisplayName("A.2: Invalid input before transaction returns INVALID_INPUT with no mutation")
        void invalidInputBeforeTransactionReturnsInvalidInput() {
            // Use invalid operation ID (version 1 instead of 4)
            UUID invalidOperationId = UUID.fromString("00000000-0000-1000-8000-000000000000");
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Invalid Op ID Test");

            long catCountBefore = countCategories();
            long opCountBefore = countOperations();
            long auditCountBefore = countAudits();

            CreateCategoryOutcome outcome = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, invalidOperationId, categoryId, label));

            // F09: Failure before transaction entry -> INVALID_INPUT
            assertThat(outcome).isInstanceOf(CreateCategoryOutcome.InvalidInput.class);

            // Verify no mutation occurred
            assertThat(countCategories()).isEqualTo(catCountBefore);
            assertThat(countOperations()).isEqualTo(opCountBefore);
            assertThat(countAudits()).isEqualTo(auditCountBefore);
        }
    }

    @Nested
    @DisplayName("Scenario B: Failure after Category insertion and before audit insertion")
    class ScenarioB_FailureAfterCategoryBeforeAudit {

        @Test
        @DisplayName("B: Semantic key collision triggers rollback - no partial state")
        void semanticKeyCollisionTriggersRollbackNoPartialState() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            CategoryId id1 = new CategoryId(UUID.randomUUID());
            CategoryId id2 = new CategoryId(UUID.randomUUID());

            // Create first category
            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, id1, CategoryLabel.prepare("Unique Scenario B")));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Record counts after first create
            long catCountAfterFirst = countCategories();
            long opCountAfterFirst = countOperations();
            long auditCountAfterFirst = countAudits();

            // F08: Attempt with duplicate semantic key (case-insensitive)
            // This should detect the collision during category insert and throw
            // CategoryDuplicateKeyException to trigger rollback
            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, id2, CategoryLabel.prepare("unique scenario b")));

            // F09: Confirmed rollback -> CONFLICT
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Conflict.class);

            // Verify no partial state - counts unchanged
            assertThat(countCategories()).isEqualTo(catCountAfterFirst);
            assertThat(countOperations()).isEqualTo(opCountAfterFirst);
            assertThat(countAudits()).isEqualTo(auditCountAfterFirst);

            // Verify second category does not exist
            ObserveCategoryOutcome observe = observeCategory.execute(
                    ObserveCategoryRequest.of(PRINCIPAL, id2));
            assertThat(observe).isInstanceOf(ObserveCategoryOutcome.NotFound.class);
        }
    }

    @Nested
    @DisplayName("Scenario C: Adjudicated Category ID conflict with no durable effects")
    class ScenarioC_DuplicateCategoryId {

        @Test
        @DisplayName("C: Duplicate Category ID leaves all three tables unchanged")
        void duplicateCategoryIdLeavesAllThreeTablesUnchanged() {
            UUID op1 = UUID.randomUUID();
            CategoryId id1 = new CategoryId(UUID.randomUUID());

            // Create first category to establish baseline
            createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, id1, CategoryLabel.prepare("Baseline C")));

            // Record independent counts
            long catCount = countCategories();
            long opCount = countOperations();
            long auditCount = countAudits();

            // Attempt operation that will fail due to duplicate category ID
            UUID op2 = UUID.randomUUID();
            CreateCategoryOutcome result = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, id1, CategoryLabel.prepare("Different Label")));

            assertThat(result).isInstanceOf(CreateCategoryOutcome.Conflict.class);

            // F09: Verify all three tables independently unchanged
            assertThat(countCategories())
                    .as("Category table should be unchanged after duplicate ID conflict")
                    .isEqualTo(catCount);
            assertThat(countOperations())
                    .as("Operation table should be unchanged after duplicate ID conflict")
                    .isEqualTo(opCount);
            assertThat(countAudits())
                    .as("Audit table should be unchanged after duplicate ID conflict")
                    .isEqualTo(auditCount);
        }
    }

    @Nested
    @DisplayName("Scenario D: Reuse of semantic key following confirmed rollback")
    class ScenarioD_KeyReuseAfterRollback {

        @Test
        @DisplayName("D: CategoryId can be reused after rollback")
        void categoryIdCanBeReusedAfterRollback() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            UUID op3 = UUID.randomUUID();
            CategoryId firstId = new CategoryId(UUID.randomUUID());
            CategoryId secondId = new CategoryId(UUID.randomUUID());

            // Create first category with specific label
            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, firstId, CategoryLabel.prepare("Taken Label D")));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Attempt to create with same semantic key (collision) - should rollback
            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, secondId, CategoryLabel.prepare("taken label d")));
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Conflict.class);

            // F08/F09: The categoryId (secondId) should now be available for reuse
            // because the transaction was rolled back
            CreateCategoryOutcome result3 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op3, secondId, CategoryLabel.prepare("Actually Unique D")));
            assertThat(result3).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Verify the category exists with the new label
            ObserveCategoryOutcome observe = observeCategory.execute(
                    ObserveCategoryRequest.of(PRINCIPAL, secondId));
            assertThat(observe).isInstanceOf(ObserveCategoryOutcome.Found.class);
            assertThat(((ObserveCategoryOutcome.Found) observe).reference().displayLabel())
                    .isEqualTo("Actually Unique D");
        }
    }

    @Test
    void transactionAcquisitionFailureReturnsUnavailableWithoutEnteringWriteCallback() {
        var entered = new AtomicBoolean();
        var acquisitionAttempted = new AtomicBoolean();
        var unavailable = transaction(new DataSourceTransactionManager(dataSource) {
            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) {
                acquisitionAttempted.set(true);
                throw new CannotCreateTransactionException("Injected failure acquiring write transaction");
            }
        });
        TransactionOperations observedEntry = new TransactionTemplate(unavailable.getTransactionManager(), unavailable) {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return super.execute(status -> {
                    entered.set(true);
                    return action.doInTransaction(status);
                });
            }
        };
        var before = counts();
        var result = new CreateCategory(authorization, persistence, observedEntry, reads)
                .execute(request("Pre-entry acquisition"));
        assertThat(result).isInstanceOf(CreateCategoryOutcome.Unavailable.class);
        assertThat(acquisitionAttempted).isTrue();
        assertThat(entered).isFalse();
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void unrecognizedOperationConstraintReturnsUnavailableWithoutInventingDuplicateEvidence() {
        String principal = "unknown-conflict-test";
        var category = new CreateCategory(TestCategoryAuthorizationAdapter.grantAll(principal), persistence, writes, reads);
        jdbc.sql("""
                CREATE UNIQUE INDEX category_test_unrecognized_operation
                ON category.category_operation (principal_reference)
                WHERE principal_reference = 'unknown-conflict-test'
                """).update();
        try {
            var first = CreateCategoryRequest.of(principal, UUID.randomUUID(), new CategoryId(UUID.randomUUID()),
                    CategoryLabel.prepare("Unknown constraint first Category"));
            assertThat(category.execute(first)).isInstanceOf(CreateCategoryOutcome.Created.class);
            var before = counts();
            var distinct = CreateCategoryRequest.of(principal, UUID.randomUUID(), new CategoryId(UUID.randomUUID()),
                    CategoryLabel.prepare("Unknown constraint second Category"));
            assertThat(category.execute(distinct)).isInstanceOf(CreateCategoryOutcome.Unavailable.class);
            assertThat(counts()).isEqualTo(before);
        } finally {
            jdbc.sql("DROP INDEX category.category_test_unrecognized_operation").update();
        }
    }

    @Test
    void confirmedInfrastructureRollbackReturnsUnavailableWithNoDurableEffects() {
        var before = counts();
        var request = request("Confirmed infrastructure rollback");
        assertThat(new CreateCategory(authorization, failAfterWrites(), writes, reads).execute(request))
                .isInstanceOf(CreateCategoryOutcome.Unavailable.class);
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void unresolvedRollbackAcknowledgementReturnsUncertain() {
        var rollbackExecuted = new AtomicBoolean();
        var lostRollbackAck = transaction(new DataSourceTransactionManager(dataSource) {
            @Override
            protected void doRollback(DefaultTransactionStatus status) {
                super.doRollback(status);
                rollbackExecuted.set(true);
                throw new TransactionSystemException("Injected loss of rollback acknowledgement");
            }
        });
        var before = counts();
        assertThat(new CreateCategory(authorization, failAfterWrites(), lostRollbackAck, reads)
                .execute(request("Unresolved rollback acknowledgement")))
                .isInstanceOf(CreateCategoryOutcome.Uncertain.class);
        assertThat(rollbackExecuted).isTrue();
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void lostAcknowledgementProducesUncertainThenRecoveryViaReplay() {
        var commitExecuted = new AtomicBoolean();
        var lostCommitAck = transaction(new DataSourceTransactionManager(dataSource) {
            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                super.doCommit(status);
                commitExecuted.set(true);
                throw new TransactionSystemException("Injected loss of commit acknowledgement");
            }
        });
        var authorizations = spy(authorization);
        var before = counts();
        var request = request("Lost commit acknowledgement");
        assertThat(new CreateCategory(authorizations, persistence, lostCommitAck, reads).execute(request))
                .isInstanceOf(CreateCategoryOutcome.Uncertain.class);
        assertThat(commitExecuted).isTrue();

        var reference = Category.createRoot(request.categoryId(), request.label()).reference();
        assertThat(observeCategory.execute(ObserveCategoryRequest.of(PRINCIPAL, request.categoryId())))
                .isEqualTo(new ObserveCategoryOutcome.Found(reference));
        assertThat(new CreateCategory(authorizations, persistence, writes, reads).execute(request))
                .isEqualTo(new CreateCategoryOutcome.Created(reference));
        verify(authorizations, times(2)).authorizeCreate(any());
        assertThat(counts()).isEqualTo(before.plusOne());
    }

    @Test
    void confirmedCommitSurvivesExceptionAfterCompletionNotification() {
        var writesWithLateFailure = new TransactionTemplate(transactionManager, writes) {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                super.execute(action);
                throw new TransactionSystemException("Injected exception after confirmed completion");
            }
        };
        var before = counts();
        var request = request("Confirmed commit with later exception");
        assertThat(new CreateCategory(authorization, persistence, writesWithLateFailure, reads).execute(request))
                .isEqualTo(new CreateCategoryOutcome.Created(
                        Category.createRoot(request.categoryId(), request.label()).reference()));
        assertThat(counts()).isEqualTo(before.plusOne());
    }

    @Test
    void ambientTransactionCannotCreateCategory() {
        var before = counts();
        var persistenceSpy = spy(persistence);
        var category = new CreateCategory(authorization, persistenceSpy, writes, reads);
        var outcome = writes.execute(status -> category.execute(request("Ambient transaction")));
        assertThat(outcome).isInstanceOf(CreateCategoryOutcome.Unavailable.class);
        verify(persistenceSpy, never()).create(any());
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void concurrentExactReplaysConvergeOnCreatedWithOneEffect() throws Exception {
        var before = counts();
        var request = request("Concurrent exact replay");
        var expected = new CreateCategoryOutcome.Created(
                Category.createRoot(request.categoryId(), request.label()).reference());
        assertThat(compete(index -> request)).hasSize(10).containsOnly(expected);
        assertThat(counts()).isEqualTo(before.plusOne());
    }

    @Test
    void concurrentConflictingOperationsCannotProduceDuplicateEffects() throws Exception {
        var categoryId = new CategoryId(UUID.randomUUID());
        assertSingleWinner(index -> CreateCategoryRequest.of(PRINCIPAL, UUID.randomUUID(), categoryId,
                CategoryLabel.prepare("Concurrent Category ID " + index)));
    }

    @Test
    void concurrentConflictingSemanticKeysCannotProduceDuplicates() throws Exception {
        assertSingleWinner(index -> request(index % 2 == 0 ? "Concurrent semantic key" : "CONCURRENT SEMANTIC KEY"));
    }

    @Test
    void sameOperationWithChangedBindingsHasOneWinner() throws Exception {
        var operationId = UUID.randomUUID();
        assertSingleWinner(index -> CreateCategoryRequest.of(PRINCIPAL, operationId,
                new CategoryId(UUID.randomUUID()), CategoryLabel.prepare("Conflicting operation binding " + index)));
    }

    private void assertSingleWinner(IntFunction<CreateCategoryRequest> requests) throws Exception {
        var before = counts();
        var outcomes = compete(requests);
        assertThat(outcomes.stream().filter(CreateCategoryOutcome.Created.class::isInstance).count()).isEqualTo(1);
        assertThat(outcomes.stream().filter(CreateCategoryOutcome.Conflict.class::isInstance).count()).isEqualTo(9);
        assertThat(outcomes).hasSize(10).noneMatch(CreateCategoryOutcome.Uncertain.class::isInstance);
        assertThat(counts()).isEqualTo(before.plusOne());
    }

    private List<CreateCategoryOutcome> compete(IntFunction<CreateCategoryRequest> requests) throws Exception {
        int workers = 10;
        var ready = new CountDownLatch(workers);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(workers);
        try {
            var futures = new ArrayList<Future<CreateCategoryOutcome>>();
            for (int i = 0; i < workers; i++) {
                var request = requests.apply(i);
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start signal timed out");
                    return createCategory.execute(request);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).as("Every worker reached the start gate").isTrue();
            start.countDown();
            executor.shutdown();
            assertThat(executor.awaitTermination(60, TimeUnit.SECONDS)).as("Every worker finished").isTrue();
            var outcomes = new ArrayList<CreateCategoryOutcome>();
            for (var future : futures) outcomes.add(future.get());
            return outcomes;
        } finally {
            executor.shutdownNow();
        }
    }

    private PostgresCategoryPersistenceAdapter failAfterWrites() {
        var adapter = spy(persistence);
        doAnswer(call -> {
            assertThat(call.callRealMethod()).isInstanceOf(CategoryCreateResult.Created.class);
            throw new DataAccessResourceFailureException("Injected failure after Category writes");
        }).when(adapter).create(any());
        return adapter;
    }

    private TransactionTemplate transaction(PlatformTransactionManager manager) {
        return new TransactionTemplate(manager, writes);
    }

    private static CreateCategoryRequest request(String label) {
        return CreateCategoryRequest.of(PRINCIPAL, UUID.randomUUID(), new CategoryId(UUID.randomUUID()),
                CategoryLabel.prepare(label));
    }

    private Effects counts() {
        return new Effects(countCategories(), countOperations(), countAudits());
    }

    private record Effects(long categories, long operations, long audits) {
        Effects plusOne() {
            return new Effects(categories + 1, operations + 1, audits + 1);
        }
    }

    // Helper methods

    private long countCategories() {
        return reads.execute(status ->
                jdbc.sql("SELECT count(*) FROM category.category").query(Long.class).single());
    }

    private long countOperations() {
        return reads.execute(status ->
                jdbc.sql("SELECT count(*) FROM category.category_operation").query(Long.class).single());
    }

    private long countAudits() {
        return reads.execute(status ->
                jdbc.sql("SELECT count(*) FROM category.category_audit").query(Long.class).single());
    }

}
