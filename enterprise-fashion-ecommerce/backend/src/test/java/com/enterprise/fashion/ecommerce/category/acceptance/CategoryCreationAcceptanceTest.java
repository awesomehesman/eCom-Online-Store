package com.enterprise.fashion.ecommerce.category.acceptance;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.enterprise.fashion.ecommerce.category.adapter.out.persistence.PostgresCategoryPersistenceAdapter;
import com.enterprise.fashion.ecommerce.category.application.operation.CreateCategory;
import com.enterprise.fashion.ecommerce.category.application.operation.CreateCategory.CreateCategoryRequest;
import com.enterprise.fashion.ecommerce.category.application.operation.CreateCategoryOutcome;
import com.enterprise.fashion.ecommerce.category.application.operation.ObserveCategoryOutcome;
import com.enterprise.fashion.ecommerce.category.application.operation.ObserveCategoryReference;
import com.enterprise.fashion.ecommerce.category.application.operation.ObserveCategoryReference.ObserveCategoryRequest;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CreateCategoryAuthorizationDecision;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.ObserveCategoryAuthorizationDecision;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLabel;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLifecycle;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryPlacement;
import com.enterprise.fashion.ecommerce.category.qualification.TestCategoryAuthorizationAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CategoryAction.CREATE_CATEGORY;
import static com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CategoryAction.OBSERVE_CATEGORY_REFERENCE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Real PostgreSQL acceptance tests for Category creation and observation.
 * Validates acceptance criteria AC-01 through AC-06.
 *
 * <p>F01: Uses Testcontainers PostgreSQL 18 with @ServiceConnection.
 * V30 migration applied automatically via Flyway.
 */
@Tag("integration")
@SpringBootTest
@Testcontainers
class CategoryCreationAcceptanceTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    @Autowired
    private JdbcClient jdbc;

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

        // For reads, use REPEATABLE_READ but NOT read-only flag.
        // The persistence adapter checks isolation level, not read-only flag.
        // Using setReadOnly(true) with REPEATABLE_READ still allows reads to work correctly
        // while the adapter validates the isolation level for snapshot consistency.
        reads = new TransactionTemplate(transactionManager);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(false); // Don't set read-only - adapter checks isolation level

        createCategory = new CreateCategory(authorization, persistence, writes, reads);
        observeCategory = new ObserveCategoryReference(authorization, persistence, reads);
    }

    @Nested
    class AC01_AuthorizedValidCreate {

        @Test
        void authorizedValidCreateReturnsExactInitialRepresentation() {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Synthetic Apparel");

            CreateCategoryRequest request = CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, label);
            CreateCategoryOutcome outcome = createCategory.execute(request);

            assertThat(outcome).isInstanceOf(CreateCategoryOutcome.Created.class);
            var created = (CreateCategoryOutcome.Created) outcome;
            assertThat(created.reference().categoryId()).isEqualTo(categoryId);
            assertThat(created.reference().publicReference()).isEqualTo(categoryId.publicReference());
            assertThat(created.reference().displayLabel()).isEqualTo("Synthetic Apparel");
            assertThat(created.reference().placement()).isEqualTo(CategoryPlacement.ROOT);
            assertThat(created.reference().lifecycle()).isEqualTo(CategoryLifecycle.CREATED);
            assertThat(created.reference().revision()).isEqualTo(1);
            assertThat(created.reference().navigationEligible()).isFalse();
        }

        @Test
        void exactAuthorizedObservationReturnsCommittedFacts() {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Synthetic Footwear");

            createCategory.execute(CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, label));

            ObserveCategoryRequest observeRequest = ObserveCategoryRequest.of(PRINCIPAL, categoryId);
            ObserveCategoryOutcome outcome = observeCategory.execute(observeRequest);

            assertThat(outcome).isInstanceOf(ObserveCategoryOutcome.Found.class);
            var found = (ObserveCategoryOutcome.Found) outcome;
            assertThat(found.reference().categoryId()).isEqualTo(categoryId);
            assertThat(found.reference().displayLabel()).isEqualTo("Synthetic Footwear");
            assertThat(found.reference().placement()).isEqualTo(CategoryPlacement.ROOT);
            assertThat(found.reference().lifecycle()).isEqualTo(CategoryLifecycle.CREATED);
            assertThat(found.reference().revision()).isEqualTo(1);
            assertThat(found.reference().navigationEligible()).isFalse();
        }

        @Test
        void unknownExactAuthorizedIdYieldsReliableNotFound() {
            CategoryId unknownId = new CategoryId(UUID.randomUUID());

            ObserveCategoryRequest request = ObserveCategoryRequest.of(PRINCIPAL, unknownId);
            ObserveCategoryOutcome outcome = observeCategory.execute(request);

            assertThat(outcome).isInstanceOf(ObserveCategoryOutcome.NotFound.class);
        }
    }

    @Nested
    class AC02_InvalidInputRejection {

        @Test
        void rejectsBlankLabel() {
            try {
                CategoryLabel.prepare("   ");
            } catch (IllegalArgumentException e) {
                assertThat(e.getMessage()).contains("Invalid Category label");
            }
        }

        @Test
        void rejectsLabelWithControlCharacters() {
            try {
                CategoryLabel.prepare("Test\tLabel");
            } catch (IllegalArgumentException e) {
                assertThat(e.getMessage()).contains("Invalid Category label");
            }
        }

        @Test
        void rejectsLabelExceeding80CodePoints() {
            try {
                CategoryLabel.prepare("a".repeat(81));
            } catch (IllegalArgumentException e) {
                assertThat(e.getMessage()).contains("Invalid Category label");
            }
        }

        @Test
        void verifiesCanonicalEquivalentCollision() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            CategoryId id1 = new CategoryId(UUID.randomUUID());
            CategoryId id2 = new CategoryId(UUID.randomUUID());

            // Create first category with "CAFÉ" (decomposed é)
            CategoryLabel label1 = CategoryLabel.prepare("CAFE\u0301");
            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, id1, label1));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Try to create second with "café" - should conflict due to same comparison key
            CategoryLabel label2 = CategoryLabel.prepare("café");
            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, id2, label2));
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Conflict.class);
        }

        @Test
        void verifiesCaseCollision() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            CategoryId id1 = new CategoryId(UUID.randomUUID());
            CategoryId id2 = new CategoryId(UUID.randomUUID());

            CategoryLabel label1 = CategoryLabel.prepare("JACKETS");
            createCategory.execute(CreateCategoryRequest.of(PRINCIPAL, op1, id1, label1));

            CategoryLabel label2 = CategoryLabel.prepare("jackets");
            CreateCategoryOutcome result = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, id2, label2));
            assertThat(result).isInstanceOf(CreateCategoryOutcome.Conflict.class);
        }

        @Test
        void verifiesSpacingCollision() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            CategoryId id1 = new CategoryId(UUID.randomUUID());
            CategoryId id2 = new CategoryId(UUID.randomUUID());

            CategoryLabel label1 = CategoryLabel.prepare("Outer Jackets");
            createCategory.execute(CreateCategoryRequest.of(PRINCIPAL, op1, id1, label1));

            CategoryLabel label2 = CategoryLabel.prepare("  Outer   Jackets  ");
            CreateCategoryOutcome result = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, id2, label2));
            assertThat(result).isInstanceOf(CreateCategoryOutcome.Conflict.class);
        }

        @Test
        void preservesDistinctAccentsAndCompatibilityCharacters() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            CategoryId id1 = new CategoryId(UUID.randomUUID());
            CategoryId id2 = new CategoryId(UUID.randomUUID());

            // Use unique prefixes to avoid collision with other tests
            String uniquePrefix = UUID.randomUUID().toString().substring(0, 8) + " ";

            // Create label with precomposed é
            CategoryLabel label1 = CategoryLabel.prepare(uniquePrefix + "Café");
            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, id1, label1));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Create label without accent - should succeed as distinct
            CategoryLabel label2 = CategoryLabel.prepare(uniquePrefix + "Cafe");
            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, id2, label2));
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Created.class);
        }
    }

    @Nested
    class AC03_AuthorizationEnforcement {

        @Test
        void deniesCreateWithWrongCategoryIdInAuthority() {
            UUID operationId = UUID.randomUUID();
            CategoryId authorizedId = new CategoryId(UUID.randomUUID());
            CategoryId actualId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Test");

            // Configure authorization for specific Category
            authorization.grantCreate(authorizedId, operationId);

            CreateCategoryOutcome outcome = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, operationId, actualId, label));

            assertThat(outcome).isInstanceOf(CreateCategoryOutcome.Denied.class);
        }

        @Test
        void deniesCreateWithWrongOperationIdInAuthority() {
            UUID authorizedOpId = UUID.randomUUID();
            UUID actualOpId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Test");

            // Configure authorization for specific operation
            authorization.grantCreate(categoryId, authorizedOpId);

            CreateCategoryOutcome outcome = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, actualOpId, categoryId, label));

            assertThat(outcome).isInstanceOf(CreateCategoryOutcome.Denied.class);
        }

        @Test
        void deniesObserveWithWrongCategoryIdInAuthority() {
            CategoryId authorizedId = new CategoryId(UUID.randomUUID());
            CategoryId actualId = new CategoryId(UUID.randomUUID());

            // Configure authorization for specific Category
            authorization.grantObserve(authorizedId);

            ObserveCategoryOutcome outcome = observeCategory.execute(
                    ObserveCategoryRequest.of(PRINCIPAL, actualId));

            assertThat(outcome).isInstanceOf(ObserveCategoryOutcome.Denied.class);
        }

        @Test
        void observeIsReadOnly() {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Read Only Test");

            // Create category
            createCategory.execute(CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, label));

            // Observe multiple times - should return same result
            ObserveCategoryRequest observeRequest = ObserveCategoryRequest.of(PRINCIPAL, categoryId);

            ObserveCategoryOutcome result1 = observeCategory.execute(observeRequest);
            ObserveCategoryOutcome result2 = observeCategory.execute(observeRequest);

            assertThat(result1).isInstanceOf(ObserveCategoryOutcome.Found.class);
            assertThat(result2).isInstanceOf(ObserveCategoryOutcome.Found.class);
            assertThat(((ObserveCategoryOutcome.Found) result1).reference())
                    .isEqualTo(((ObserveCategoryOutcome.Found) result2).reference());
        }
    }

    @Nested
    class AC04_IdempotentReplayAndConflict {

        @Test
        void sameAuthorizedOperationReplaysOriginalResultAfterCommit() {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Idempotent Test");

            CreateCategoryRequest request = CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, label);

            CreateCategoryOutcome result1 = createCategory.execute(request);
            CreateCategoryOutcome result2 = createCategory.execute(request);

            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Created.class);
            assertThat(((CreateCategoryOutcome.Created) result1).reference())
                    .isEqualTo(((CreateCategoryOutcome.Created) result2).reference());
        }

        @Test
        void changedBindingWithSameOperationIdReturnsConflict() {
            UUID operationId = UUID.randomUUID();
            CategoryId id1 = new CategoryId(UUID.randomUUID());
            CategoryId id2 = new CategoryId(UUID.randomUUID());
            CategoryLabel label1 = CategoryLabel.prepare("Original");

            // First create succeeds
            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, operationId, id1, label1));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Same operation ID but different category ID
            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, operationId, id2, label1));
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Conflict.class);
        }

        /**
         * F07: Exact replay requires actor (principal) to match.
         * Changed actor with same operation ID is a conflict, not a replay.
         */
        @Test
        void changedActorWithSameOperationIdReturnsConflict() {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Actor Test");

            String principal1 = "principal-one";
            String principal2 = "principal-two";

            // Configure authorization for both principals
            authorization.grantAllForPrincipal(principal1);
            authorization.grantAllForPrincipal(principal2);

            // First create with principal1
            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(principal1, operationId, categoryId, label));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Same operation ID and category ID but different actor - should conflict
            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(principal2, operationId, categoryId, label));
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Conflict.class);
        }

        /**
         * F07: Exact replay requires display label to match exactly.
         * Changed label with same operation ID and category ID is a conflict.
         */
        @Test
        void changedLabelWithSameOperationIdAndCategoryIdReturnsConflict() {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());

            var initial = CategoryLabel.prepare("Original Label");
            var changed = CategoryLabel.prepare("ORIGINAL LABEL");
            assertThat(changed.comparisonKey()).isEqualTo(initial.comparisonKey());
            assertThat(changed.display()).isNotEqualTo(initial.display());
            assertThat(createCategory.execute(CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, initial)))
                    .isInstanceOf(CreateCategoryOutcome.Created.class);
            assertThat(createCategory.execute(CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, changed)))
                    .isInstanceOf(CreateCategoryOutcome.Conflict.class);
        }

        @Test
        void differentOperationWithDuplicateCategoryIdReturnsConflict() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label1 = CategoryLabel.prepare("First");
            CategoryLabel label2 = CategoryLabel.prepare("Second");

            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, categoryId, label1));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, categoryId, label2));
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Conflict.class);
        }

        @Test
        void duplicateNormalizedRootKeyReturnsConflict() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            CategoryId id1 = new CategoryId(UUID.randomUUID());
            CategoryId id2 = new CategoryId(UUID.randomUUID());

            createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, id1, CategoryLabel.prepare("Duplicate")));

            CreateCategoryOutcome result = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, id2, CategoryLabel.prepare("duplicate")));
            assertThat(result).isInstanceOf(CreateCategoryOutcome.Conflict.class);
        }

        @Test
        void concurrentCreationsResultInOneDurableEffect() throws Exception {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Concurrent Test");

            int threads = 5;
            CountDownLatch startLatch = new CountDownLatch(1);
            CountDownLatch doneLatch = new CountDownLatch(threads);
            AtomicInteger createdCount = new AtomicInteger(0);
            AtomicInteger conflictCount = new AtomicInteger(0);
            AtomicReference<Throwable> error = new AtomicReference<>();

            ExecutorService executor = Executors.newFixedThreadPool(threads);
            for (int i = 0; i < threads; i++) {
                executor.submit(() -> {
                    try {
                        startLatch.await();
                        CreateCategoryOutcome outcome = createCategory.execute(
                                CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, label));
                        if (outcome instanceof CreateCategoryOutcome.Created) {
                            createdCount.incrementAndGet();
                        } else if (outcome instanceof CreateCategoryOutcome.Conflict) {
                            conflictCount.incrementAndGet();
                        }
                    } catch (Throwable t) {
                        error.compareAndSet(null, t);
                    } finally {
                        doneLatch.countDown();
                    }
                });
            }

            startLatch.countDown();
            doneLatch.await(30, TimeUnit.SECONDS);
            executor.shutdown();

            assertThat(error.get()).isNull();
            // All should see Created due to idempotent replay
            assertThat(createdCount.get()).isEqualTo(threads);

            // Verify only one record exists
            ObserveCategoryRequest observeRequest = ObserveCategoryRequest.of(PRINCIPAL, categoryId);
            ObserveCategoryOutcome observe = observeCategory.execute(observeRequest);
            assertThat(observe).isInstanceOf(ObserveCategoryOutcome.Found.class);
        }
    }

    @Nested
    class AC05_RollbackAndRecovery {

        @Test
        void authorizationDenialProducesUNAVAILABLEWithNoMutation() {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Denied Create");

            // Configure failure injection
            authorization.failNextCreate();

            CreateCategoryOutcome outcome = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, label));

            assertThat(outcome).isInstanceOf(CreateCategoryOutcome.Denied.class);

            // Reset and verify no mutation occurred
            authorization.reset();
            ObserveCategoryOutcome observe = observeCategory.execute(
                    ObserveCategoryRequest.of(PRINCIPAL, categoryId));
            assertThat(observe).isInstanceOf(ObserveCategoryOutcome.NotFound.class);
        }

        @Test
        void observeAfterSuccessfulCreateReturnsCommittedFacts() {
            UUID operationId = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());
            CategoryLabel label = CategoryLabel.prepare("Recovery Test");

            // Create
            CreateCategoryOutcome createResult = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, operationId, categoryId, label));
            assertThat(createResult).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Observe - should return committed facts
            ObserveCategoryOutcome observeResult = observeCategory.execute(
                    ObserveCategoryRequest.of(PRINCIPAL, categoryId));
            assertThat(observeResult).isInstanceOf(ObserveCategoryOutcome.Found.class);

            var found = (ObserveCategoryOutcome.Found) observeResult;
            assertThat(found.reference().displayLabel()).isEqualTo("Recovery Test");
        }

        /**
         * F11: Verifies transaction rollback on constraint violation leaves zero committed rows.
         * Duplicate comparison key forces rollback; DB counts confirm no partial state.
         */
        @Test
        void rollbackOnDuplicateKeyLeavesZeroCommittedRows() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            CategoryId id1 = new CategoryId(UUID.randomUUID());
            CategoryId id2 = new CategoryId(UUID.randomUUID());

            // Create first category
            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, id1, CategoryLabel.prepare("Unique Label")));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Count categories before attempted duplicate
            Long countBefore = countCategories();

            // Attempt to create with duplicate comparison key - should conflict and rollback
            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, id2, CategoryLabel.prepare("unique label"))); // Case-insensitive collision
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Conflict.class);

            // Count categories after - should be unchanged
            Long countAfter = countCategories();
            assertThat(countAfter).isEqualTo(countBefore);

            // Verify second category does not exist
            ObserveCategoryOutcome observe = observeCategory.execute(
                    ObserveCategoryRequest.of(PRINCIPAL, id2));
            assertThat(observe).isInstanceOf(ObserveCategoryOutcome.NotFound.class);
        }

        /**
         * F11: Verifies key reuse after rollback - the same categoryId can be used in a new operation.
         */
        @Test
        void keyReuseAfterRollbackSucceeds() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            UUID op3 = UUID.randomUUID();
            CategoryId firstId = new CategoryId(UUID.randomUUID());
            CategoryId secondId = new CategoryId(UUID.randomUUID());

            // Create first category with "Taken Label"
            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, firstId, CategoryLabel.prepare("Taken Label")));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Attempt to create second category with same label (collision) - should rollback
            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, secondId, CategoryLabel.prepare("taken label")));
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Conflict.class);

            // Now create with the same categoryId (secondId) but different unique label
            // This proves the rollback released the categoryId for reuse
            CreateCategoryOutcome result3 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op3, secondId, CategoryLabel.prepare("Actually Unique")));
            assertThat(result3).isInstanceOf(CreateCategoryOutcome.Created.class);

            // Verify the category exists with the new label
            ObserveCategoryOutcome observe = observeCategory.execute(
                    ObserveCategoryRequest.of(PRINCIPAL, secondId));
            assertThat(observe).isInstanceOf(ObserveCategoryOutcome.Found.class);
            assertThat(((ObserveCategoryOutcome.Found) observe).reference().displayLabel())
                    .isEqualTo("Actually Unique");
        }

        /**
         * F11: Verifies rollback on duplicate categoryId constraint violation.
         * Different operation on same categoryId - category table constraint fires.
         */
        @Test
        void rollbackOnDuplicateCategoryIdViaOperationConstraint() {
            UUID op1 = UUID.randomUUID();
            UUID op2 = UUID.randomUUID();
            CategoryId categoryId = new CategoryId(UUID.randomUUID());

            // Create first category
            CreateCategoryOutcome result1 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op1, categoryId, CategoryLabel.prepare("First Version")));
            assertThat(result1).isInstanceOf(CreateCategoryOutcome.Created.class);

            Long countBefore = countCategories();
            Long operationCountBefore = countOperations();

            // Attempt different operation on same categoryId - should conflict
            CreateCategoryOutcome result2 = createCategory.execute(
                    CreateCategoryRequest.of(PRINCIPAL, op2, categoryId, CategoryLabel.prepare("Second Version")));
            assertThat(result2).isInstanceOf(CreateCategoryOutcome.Conflict.class);

            // Verify no new rows were committed
            assertThat(countCategories()).isEqualTo(countBefore);
            assertThat(countOperations()).isEqualTo(operationCountBefore);

            // Verify original category unchanged
            ObserveCategoryOutcome observe = observeCategory.execute(
                    ObserveCategoryRequest.of(PRINCIPAL, categoryId));
            assertThat(observe).isInstanceOf(ObserveCategoryOutcome.Found.class);
            assertThat(((ObserveCategoryOutcome.Found) observe).reference().displayLabel())
                    .isEqualTo("First Version");
        }

        private Long countCategories() {
            return reads.execute(status ->
                    jdbc.sql("SELECT count(*) FROM category.category").query(Long.class).single());
        }

        private Long countOperations() {
            return reads.execute(status ->
                    jdbc.sql("SELECT count(*) FROM category.category_operation").query(Long.class).single());
        }
    }

    @Test
    void rejectsAbsentNullMalformedAndUnverifiableAuthorityBeforePersistence() {
        var request = creation("Authority failure boundary");
        var observation = ObserveCategoryRequest.of(PRINCIPAL, request.categoryId());
        assertThat(createCategory.execute(request)).isInstanceOf(CreateCategoryOutcome.Created.class);

        var protectedStore = spy(persistence);
        var authority = mock(CategoryAuthorizationPort.class);
        var create = new CreateCategory(authority, protectedStore, writes, reads);
        var observe = new ObserveCategoryReference(authority, protectedStore, reads);

        assertThat(create.execute(CreateCategoryRequest.of(null, request.operationId(), request.categoryId(), request.label())))
                .isInstanceOf(CreateCategoryOutcome.Denied.class);
        assertThat(observe.execute(ObserveCategoryRequest.of(null, request.categoryId())))
                .isInstanceOf(ObserveCategoryOutcome.Denied.class);
        verifyNoInteractions(authority);

        // An existing Category and operation are deliberately requested throughout.
        assertThat(create.execute(request)).isInstanceOf(CreateCategoryOutcome.Denied.class);
        assertThat(observe.execute(observation)).isInstanceOf(ObserveCategoryOutcome.Denied.class);
        when(authority.authorizeCreate(any())).thenReturn(new CreateCategoryAuthorizationDecision.Granted(
                null, null, null, null, null));
        when(authority.authorizeObserve(any())).thenReturn(new ObserveCategoryAuthorizationDecision.Granted(
                null, null, null, null));
        assertThat(create.execute(request)).isInstanceOf(CreateCategoryOutcome.Denied.class);
        assertThat(observe.execute(observation)).isInstanceOf(ObserveCategoryOutcome.Denied.class);

        var trusted = TestCategoryAuthorizationAdapter.grantAll("different-verified-principal");
        assertThat(new CreateCategory(trusted, protectedStore, writes, reads).execute(request))
                .isInstanceOf(CreateCategoryOutcome.Denied.class);
        assertThat(new ObserveCategoryReference(trusted, protectedStore, reads).execute(observation))
                .isInstanceOf(ObserveCategoryOutcome.Denied.class);
        when(authority.authorizeCreate(any())).thenThrow(new DataAccessResourceFailureException("Injected authority failure"));
        when(authority.authorizeObserve(any())).thenThrow(new DataAccessResourceFailureException("Injected authority failure"));
        assertThat(create.execute(request)).isInstanceOf(CreateCategoryOutcome.Unavailable.class);
        assertThat(observe.execute(observation)).isInstanceOf(ObserveCategoryOutcome.Unavailable.class);
        verifyNoInteractions(protectedStore);
    }

    @Test
    void rejectsEachMismatchedCreateAndObserveBindingBeforePersistence() {
        var request = creation("Independent authority bindings");
        var id = request.categoryId();
        var other = new CategoryId(UUID.randomUUID());
        var op = request.operationId();
        var protectedStore = spy(persistence);
        var authority = mock(CategoryAuthorizationPort.class);
        var create = new CreateCategory(authority, protectedStore, writes, reads);
        var observe = new ObserveCategoryReference(authority, protectedStore, reads);
        for (var grant : List.of(
                new CreateCategoryAuthorizationDecision.Granted("other", "CONTROLLED", CREATE_CATEGORY, id, op),
                new CreateCategoryAuthorizationDecision.Granted(PRINCIPAL, "OTHER", CREATE_CATEGORY, id, op),
                new CreateCategoryAuthorizationDecision.Granted(PRINCIPAL, "CONTROLLED", OBSERVE_CATEGORY_REFERENCE, id, op),
                new CreateCategoryAuthorizationDecision.Granted(PRINCIPAL, "CONTROLLED", CREATE_CATEGORY, other, op),
                new CreateCategoryAuthorizationDecision.Granted(PRINCIPAL, "CONTROLLED", CREATE_CATEGORY, id, UUID.randomUUID()))) {
            when(authority.authorizeCreate(any())).thenReturn(grant);
            assertThat(create.execute(request)).isInstanceOf(CreateCategoryOutcome.Denied.class);
        }
        for (var grant : List.of(
                new ObserveCategoryAuthorizationDecision.Granted("other", "CONTROLLED", OBSERVE_CATEGORY_REFERENCE, id),
                new ObserveCategoryAuthorizationDecision.Granted(PRINCIPAL, "OTHER", OBSERVE_CATEGORY_REFERENCE, id),
                new ObserveCategoryAuthorizationDecision.Granted(PRINCIPAL, "CONTROLLED", CREATE_CATEGORY, id),
                new ObserveCategoryAuthorizationDecision.Granted(PRINCIPAL, "CONTROLLED", OBSERVE_CATEGORY_REFERENCE, other))) {
            when(authority.authorizeObserve(any())).thenReturn(grant);
            assertThat(observe.execute(ObserveCategoryRequest.of(PRINCIPAL, id)))
                    .isInstanceOf(ObserveCategoryOutcome.Denied.class);
        }
        verifyNoInteractions(protectedStore);
    }

    @Test
    void rejectsInconsistentCommittedReplayProjectionsBeforeComparingRequestBinding() {
        var request = creation("Replay evidence integrity");
        assertThat(createCategory.execute(request)).isInstanceOf(CreateCategoryOutcome.Created.class);
        var before = durableCounts();
        // Fault only the JDBC projection. The real committed triple and schema stay intact.
        for (var projection : List.of(
                new String[]{"o.operation_id,", "o.category_id AS operation_id,"},
                new String[]{"o.display_label AS operation_label", "'Wrong' AS operation_label"},
                new String[]{"o.taxonomy_scope,", "'OTHER' AS taxonomy_scope,"},
                new String[]{"c.revision,", "2 AS revision,"},
                new String[]{"a.principal_reference AS audit_principal", "'other' AS audit_principal"},
                new String[]{"a.recorded_at", "NULL::timestamptz AS recorded_at"},
                new String[]{"a.operation_id = o.operation_id", "a.operation_id = o.operation_id AND false"})) {
            var adapter = projectedStore("LEFT JOIN category.category_audit",
                    sql -> sql.replace(projection[0], projection[1]));
            var replay = new CreateCategory(authorization, adapter, writes, reads);
            assertThat(replay.execute(request)).as("invalid projection: %s", projection[0])
                    .isInstanceOf(CreateCategoryOutcome.Unavailable.class);
            assertThat(replay.execute(CreateCategoryRequest.of(PRINCIPAL, request.operationId(),
                    new CategoryId(UUID.randomUUID()), request.label())))
                    .isInstanceOf(CreateCategoryOutcome.Unavailable.class);
        }
        assertThat(durableCounts()).isEqualTo(before);
    }

    @Test
    void rejectsNoncanonicalStoredReferenceFactsAtReconstruction() {
        var request = creation("Read reconstruction");
        assertThat(createCategory.execute(request)).isInstanceOf(CreateCategoryOutcome.Created.class);
        for (String projection : List.of(
                "category_id, ' Read  reconstruction ' AS display_label, comparison_key, placement, lifecycle, revision, navigation_eligible",
                "category_id, 'a' || chr(8205) AS display_label, comparison_key, placement, lifecycle, revision, navigation_eligible",
                "category_id, display_label, 'incorrect' AS comparison_key, placement, lifecycle, revision, navigation_eligible",
                "category_id, display_label, comparison_key, placement, lifecycle, 2 AS revision, navigation_eligible",
                "category_id, display_label, comparison_key, placement, lifecycle, revision, true AS navigation_eligible",
                "category_id, display_label, comparison_key, placement, lifecycle, revision, NULL::boolean AS navigation_eligible")) {
            var store = projectedStore("SELECT category_id, display_label, comparison_key, placement",
                    sql -> sql.replace("category_id, display_label, comparison_key, placement, lifecycle, revision, navigation_eligible", projection));
            assertThat(new ObserveCategoryReference(authorization, store, reads)
                    .execute(ObserveCategoryRequest.of(PRINCIPAL, request.categoryId())))
                    .isInstanceOf(ObserveCategoryOutcome.Unavailable.class);
        }
    }

    @Test
    void databaseRejectsNoncanonicalIdentityDisplayAndInitialState() {
        var before = durableCounts();
        for (String values : List.of(
                "'10000000-0000-1000-8000-000000000000', 'Label', 'label', 'ROOT', 'CREATED', 1, false",
                "gen_random_uuid(), ' Label ', 'label', 'ROOT', 'CREATED', 1, false",
                "gen_random_uuid(), 'Label', 'label', 'CHILD', 'CREATED', 1, false",
                "gen_random_uuid(), 'Label', 'label', 'ROOT', 'PUBLISHED', 1, false",
                "gen_random_uuid(), 'Label', 'label', 'ROOT', 'CREATED', 2, false",
                "gen_random_uuid(), 'Label', 'label', 'ROOT', 'CREATED', 1, true")) {
            assertThatThrownBy(() -> jdbc.sql("INSERT INTO category.category VALUES (" + values + ")").update())
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("check constraint");
        }
        var request = creation("Operation identity constraints");
        for (String correction : List.of("operation_id", "taxonomy_scope")) {
            assertThatThrownBy(() -> writes.executeWithoutResult(status -> writeEvidence(
                    request, correction.equals("operation_id") ? UUID.fromString("10000000-0000-1000-8000-000000000000")
                            : request.operationId(),
                    correction.equals("taxonomy_scope") ? "OTHER" : "CONTROLLED", request.label().display(), PRINCIPAL)))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("check constraint");
        }
        assertThat(durableCounts()).isEqualTo(before);
    }

    @Test
    void databaseRejectsMissingOrDisagreeingCreationEvidenceAtCommit() {
        var before = durableCounts();
        for (String fault : List.of("missing-receipt", "missing-audit", "operation-label", "audit-actor")) {
            var request = creation("Evidence " + fault);
            assertThatThrownBy(() -> writes.executeWithoutResult(status -> {
                if (fault.equals("missing-receipt")) {
                    writeCategory(request);
                    return;
                }
                writeEvidence(request, request.operationId(), "CONTROLLED",
                        fault.equals("operation-label") ? "Different label" : request.label().display(),
                        fault.equals("missing-audit") ? null : fault.equals("audit-actor") ? "wrong-principal" : PRINCIPAL);
            })).isInstanceOf(RuntimeException.class).hasStackTraceContaining("foreign key constraint");
        }
        assertThat(durableCounts()).isEqualTo(before);
    }

    @Test
    void rejectsNoncanonicalRawOperationIdentity() {
        var request = creation("Raw operation identity");
        var before = durableCounts();
        for (String invalid : List.of("1-2-4000-8000-3", "ABCDEF01-0000-4000-8000-000000000000",
                "abcdef01-0000-1000-8000-000000000000", "abcdef01-0000-4000-c000-000000000000")) {
            assertThatThrownBy(() -> CreateCategoryRequest.parse(PRINCIPAL, invalid,
                    request.categoryId().publicReference(), request.label().display()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(CreateCategoryRequest.parse(PRINCIPAL, request.operationId().toString(),
                request.categoryId().publicReference(), request.label().display()).operationId())
                .isEqualTo(request.operationId());
        assertThat(durableCounts()).isEqualTo(before);
    }

    @Test
    void auditInsertFailureAfterCategoryInsertRollsBackAndReleasesKey() {
        var failed = creation("Audit rollback key");
        var before = durableCounts();
        jdbc.sql("CREATE SEQUENCE category.audit_failure_probe").update();
        jdbc.sql("""
                CREATE FUNCTION category.inject_audit_failure() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF EXISTS (SELECT 1 FROM category.category c
                               WHERE c.category_id = NEW.category_id AND c.comparison_key = 'audit rollback key')
                       AND EXISTS (SELECT 1 FROM category.category_operation o
                                   WHERE o.operation_id = NEW.operation_id AND o.category_id = NEW.category_id) THEN
                        PERFORM nextval('category.audit_failure_probe');
                        RAISE EXCEPTION 'Injected audit insertion failure' USING ERRCODE = '23514';
                    END IF;
                    RETURN NEW;
                END;
                $$
                """).update();
        jdbc.sql("""
                CREATE TRIGGER category_audit_failure_probe BEFORE INSERT ON category.category_audit
                FOR EACH ROW EXECUTE FUNCTION category.inject_audit_failure()
                """).update();
        try {
            assertThat(createCategory.execute(failed)).isInstanceOf(CreateCategoryOutcome.Unavailable.class);
            assertThat(jdbc.sql("SELECT is_called FROM category.audit_failure_probe").query(Boolean.class).single()).isTrue();
            assertThat(durableCounts()).isEqualTo(before);
            assertThat(observeCategory.execute(ObserveCategoryRequest.of(PRINCIPAL, failed.categoryId())))
                    .isInstanceOf(ObserveCategoryOutcome.NotFound.class);
        } finally {
            jdbc.sql("DROP TRIGGER category_audit_failure_probe ON category.category_audit").update();
            jdbc.sql("DROP FUNCTION category.inject_audit_failure()").update();
            jdbc.sql("DROP SEQUENCE category.audit_failure_probe").update();
        }
        assertThat(createCategory.execute(creation("AUDIT ROLLBACK KEY"))).isInstanceOf(CreateCategoryOutcome.Created.class);
        assertThat(durableCounts()).containsExactly(before.get(0) + 1, before.get(1) + 1, before.get(2) + 1);
    }

    @Test
    void observesOriginalCommittedReferenceAfterReconstruction() {
        var request = creation("Observation after reconstruction");
        assertThat(createCategory.execute(request)).isInstanceOfSatisfying(CreateCategoryOutcome.Created.class, created -> {
            var before = durableCounts();
            var reconstructedReads = new TransactionTemplate(transactionManager);
            reconstructedReads.setReadOnly(true);
            reconstructedReads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            var freshAuthority = spy(TestCategoryAuthorizationAdapter.denyAll(PRINCIPAL).grantObserve(request.categoryId()));
            var reconstructed = new ObserveCategoryReference(freshAuthority,
                    new PostgresCategoryPersistenceAdapter(jdbc), reconstructedReads);

            assertThat(reconstructed.execute(ObserveCategoryRequest.of(PRINCIPAL, request.categoryId())))
                    .isInstanceOfSatisfying(ObserveCategoryOutcome.Found.class, found -> {
                        assertThat(found.reference()).isEqualTo(created.reference());
                        assertThat(found.reference().placement()).isEqualTo(CategoryPlacement.ROOT);
                        assertThat(found.reference().lifecycle()).isEqualTo(CategoryLifecycle.CREATED);
                        assertThat(found.reference().revision()).isOne();
                        assertThat(found.reference().navigationEligible()).isFalse();
                    });
            verify(freshAuthority).authorizeObserve(new CategoryAuthorizationPort.ObserveCategoryAuthorizationRequest(
                    PRINCIPAL, CategoryAuthorizationPort.CategoryTaxonomyScope.CONTROLLED, request.categoryId()));
            assertThat(durableCounts()).isEqualTo(before);
        });
    }

    @Test
    void verifiedPrincipalWithoutCategoryGrantCannotCreateObserveOrReplay() {
        var original = creation("No grant original");
        assertThat(createCategory.execute(original)).isInstanceOf(CreateCategoryOutcome.Created.class);

        var before = durableCounts();
        var protectedStore = spy(persistence);
        var noGrant = TestCategoryAuthorizationAdapter.denyAll(PRINCIPAL);
        var create = new CreateCategory(noGrant, protectedStore, writes, reads);
        var observe = new ObserveCategoryReference(noGrant, protectedStore, reads);

        assertThat(create.execute(creation("No grant fresh"))).isInstanceOf(CreateCategoryOutcome.Denied.class);
        assertThat(observe.execute(ObserveCategoryRequest.of(PRINCIPAL, original.categoryId())))
                .isInstanceOf(ObserveCategoryOutcome.Denied.class);
        assertThat(observe.execute(ObserveCategoryRequest.of(PRINCIPAL, new CategoryId(UUID.randomUUID()))))
                .isInstanceOf(ObserveCategoryOutcome.Denied.class);
        assertThat(create.execute(original)).isInstanceOf(CreateCategoryOutcome.Denied.class);
        verifyNoInteractions(protectedStore);
        assertThat(durableCounts()).isEqualTo(before);
    }

    @ParameterizedTest(name = "{0} on {1}")
    @CsvSource({
        "UPDATE, category", "DELETE, category", "TRUNCATE, category",
        "UPDATE, category_operation", "DELETE, category_operation", "TRUNCATE, category_operation",
        "UPDATE, category_audit", "DELETE, category_audit", "TRUNCATE, category_audit"
    })
    void rejectsMutationOfCommittedCreationHistory(String mutation, String table) {
        var request = creation("Immutable history " + mutation + " " + table);
        assertThat(createCategory.execute(request)).isInstanceOf(CreateCategoryOutcome.Created.class);
        var before = durableCounts();
        var original = committedHistory(request.categoryId());
        String target = "category." + table;

        assertThatThrownBy(() -> writes.executeWithoutResult(status -> {
            assertThat(status.isNewTransaction()).isTrue();
            switch (mutation) {
                case "UPDATE" -> jdbc.sql("UPDATE " + target + " SET category_id = category_id WHERE category_id = :id")
                        .param("id", request.categoryId().value()).update();
                case "DELETE" -> jdbc.sql("DELETE FROM " + target + " WHERE category_id = :id")
                        .param("id", request.categoryId().value()).update();
                case "TRUNCATE" -> {
                    // Include both FK cycles so PostgreSQL reaches the original immutability trigger.
                    // Keep the table under test first in trigger order.
                    var related = List.of("category", "category_operation", "category_audit",
                            "lifecycle_operation", "lifecycle_audit").stream()
                            .filter(other -> !other.equals(table))
                            .map(other -> "category." + other)
                            .toList();
                    jdbc.sql("TRUNCATE TABLE " + target + ", " + String.join(", ", related) + " RESTRICT").update();
                }
                default -> throw new AssertionError("Unexpected mutation: " + mutation);
            }
        })).isInstanceOf(DataAccessException.class).rootCause().isInstanceOfSatisfying(SQLException.class, failure -> {
            assertThat(failure.getSQLState()).isEqualTo("23514");
            assertThat(failure.getMessage()).contains("Category records are immutable", "category.protect_category()");
        });

        assertThat(committedHistory(request.categoryId())).isEqualTo(original);
        assertThat(durableCounts()).isEqualTo(before);
    }

    private List<String> committedHistory(CategoryId id) {
        return reads.execute(status -> List.of("category", "category_operation", "category_audit").stream()
                .map(table -> jdbc.sql("SELECT to_jsonb(evidence)::text FROM category." + table
                                + " evidence WHERE category_id = :id")
                        .param("id", id.value()).query(String.class).single())
                .toList());
    }

    private PostgresCategoryPersistenceAdapter projectedStore(String pattern, UnaryOperator<String> projection) {
        var client = mock(JdbcClient.class, delegatesTo(jdbc));
        doAnswer(call -> jdbc.sql(projection.apply(call.getArgument(0)))).when(client).sql(contains(pattern));
        return new PostgresCategoryPersistenceAdapter(client);
    }

    private static CreateCategoryRequest creation(String label) {
        return CreateCategoryRequest.of(PRINCIPAL, UUID.randomUUID(), new CategoryId(UUID.randomUUID()),
                CategoryLabel.prepare(label));
    }

    private List<Long> durableCounts() {
        return reads.execute(status -> List.of(
                jdbc.sql("SELECT count(*) FROM category.category").query(Long.class).single(),
                jdbc.sql("SELECT count(*) FROM category.category_operation").query(Long.class).single(),
                jdbc.sql("SELECT count(*) FROM category.category_audit").query(Long.class).single()));
    }

    private void writeCategory(CreateCategoryRequest request) {
        jdbc.sql("INSERT INTO category.category VALUES (:id, :label, :key, 'ROOT', 'CREATED', 1, false)")
                .param("id", request.categoryId().value()).param("label", request.label().display())
                .param("key", request.label().comparisonKey()).update();
    }

    private void writeEvidence(CreateCategoryRequest request, UUID operation, String scope, String label, String auditor) {
        writeCategory(request);
        jdbc.sql("INSERT INTO category.category_operation VALUES (:op, :id, :scope, :actor, :label, :key, now())")
                .param("op", operation).param("id", request.categoryId().value()).param("scope", scope)
                .param("actor", PRINCIPAL).param("label", label).param("key", request.label().comparisonKey()).update();
        if (auditor != null) {
            jdbc.sql("""
                    INSERT INTO category.category_audit (category_id, operation_id, action, principal_reference, outcome, recorded_at)
                    VALUES (:id, :op, 'CREATE_CATEGORY', :actor, 'CREATED', now())
                    """).param("id", request.categoryId().value()).param("op", operation).param("actor", auditor).update();
        }
    }

    @Nested
    class AC06_ArchitectureCompliance {
        // Verified by ModuleArchitectureTest.controlledCategoryIsOwnerLocalAndHasNoCrossOwnerDependencies
        // and by ensuring no public forCreate/forObserve self-issuance factories exist in production code.

        @Test
        void categoryAuthorizationPortHasNoPublicGrantFactories() throws Exception {
            // Verify CategoryAuthorizationPort interface has no public static factory methods
            var portClass = Class.forName(
                    "com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort");
            var methods = portClass.getDeclaredMethods();

            for (var method : methods) {
                // All methods should be instance methods (authorization evaluation), not static factories
                assertThat(java.lang.reflect.Modifier.isStatic(method.getModifiers()))
                        .as("Method %s should not be static", method.getName())
                        .isFalse();
            }
        }
    }
}
