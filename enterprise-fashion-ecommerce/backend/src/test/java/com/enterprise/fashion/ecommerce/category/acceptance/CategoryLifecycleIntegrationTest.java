package com.enterprise.fashion.ecommerce.category.acceptance;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.enterprise.fashion.ecommerce.category.adapter.out.persistence.PostgresCategoryLifecycleStore;
import com.enterprise.fashion.ecommerce.category.adapter.out.persistence.PostgresCategoryPersistenceAdapter;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.*;
import com.enterprise.fashion.ecommerce.category.application.operation.CreateCategory;
import com.enterprise.fashion.ecommerce.category.application.operation.CreateCategoryOutcome;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLabel;
import com.enterprise.fashion.ecommerce.category.qualification.TestCategoryAuthorizationAdapter;
import com.enterprise.fashion.ecommerce.category.qualification.CategoryJdbcObservation;
import com.enterprise.fashion.ecommerce.product.adapter.out.persistence.ObserveClassificationProductReference;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import static com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Action.*;
import static com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Code.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@Tag("integration")
class CategoryLifecycleIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");
    private static final String REVISION = "v1_" + "0".repeat(64);
    private static HikariDataSource source;
    private static JdbcClient jdbc;
    private static TransactionTemplate reads;
    private static TransactionTemplate writes;

    @BeforeAll
    static void migrate() {
        var config = new HikariConfig();
        config.setJdbcUrl(POSTGRESQL.getJdbcUrl());
        config.setUsername(POSTGRESQL.getUsername());
        config.setPassword(POSTGRESQL.getPassword());
        source = new HikariDataSource(config);
        Flyway.configure().dataSource(source).load().migrate();
        jdbc = JdbcClient.create(source);
        var manager = new DataSourceTransactionManager(source);
        reads = new TransactionTemplate(manager);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(true);
        writes = new TransactionTemplate(manager);
        writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @AfterAll
    static void close() {
        if (source != null) source.close();
    }

    @Test
    void exactProductEvidenceDeniesSubstitutionAndDistinguishesMissingAndLegacy() {
        String id = product();
        var request = referenceRequest(id);
        var wrong = new ObserveClassificationProductReference(
                r -> new ObserveClassificationProductReference.Grant(r.caller(), r.purpose(), new ProductId("substituted")),
                reads, jdbc);
        assertThat(wrong.observe(request, deadline())).isEqualTo(ObserveClassificationProductReference.Failure.DENIED);
        assertThat(observer().observe(referenceRequest("missing-product"), deadline()))
                .isEqualTo(ObserveClassificationProductReference.Failure.NOT_FOUND);
        assertThat(observer().observe(request, deadline())).isInstanceOfSatisfying(
                ObserveClassificationProductReference.Reference.class, r -> {
                    assertThat(r.id().value()).isEqualTo(id);
                    assertThat(r.lifecycle().name()).isEqualTo("DRAFT");
                    assertThat(r.revision().value()).isEqualTo(REVISION);
                });
        jdbc.sql("UPDATE product.product SET representation_revision = NULL WHERE product_id = :id")
                .param("id", id).update();
        assertThat(observer().observe(request, deadline())).isEqualTo(ObserveClassificationProductReference.Failure.UNAVAILABLE);
    }

    @Test
    void classificationAndNavigationHaveIndependentDurableRevisions() {
        String product = product();
        UUID first = root();
        UUID second = root();
        var service = service(scope -> scope, writes);
        receipt(service.execute(command(ENABLE, null, null, first, 0)), ENABLED, 1);
        assertThat(service.execute(observe(OBSERVE_ROOTS, null))).isInstanceOfSatisfying(Roots.class,
                roots -> assertThat(roots.items()).extracting(Root::id).contains(first));
        var assign = command(ASSIGN, product, null, first, 0);
        receipt(service.execute(assign), ASSIGNED, 1);
        receipt(service.execute(command(WITHDRAW, null, null, first, 1)), WITHDRAWN, 2);
        assertThat(service.execute(observe(OBSERVE_ROOTS, null))).isInstanceOfSatisfying(Roots.class,
                roots -> assertThat(roots.items()).extracting(Root::id).doesNotContain(first));
        assertThat(service.execute(observe(OBSERVE_MEMBERSHIP, product))).isEqualTo(new Membership(first, 1));
        assertThat(service.execute(command(ENABLE, null, null, first, 2))).isEqualTo(CONFLICT);
        receipt(service.execute(command(RECLASSIFY, product, first, second, 1)), RECLASSIFIED, 2);
        assertThat(service.execute(command(UNCLASSIFY, product, second, null, 1))).isEqualTo(CONFLICT);
        receipt(service.execute(command(UNCLASSIFY, product, second, null, 2)), UNCLASSIFIED, 3);
        assertThat(service.execute(observe(OBSERVE_MEMBERSHIP, product))).isEqualTo(new Membership(null, 3));
        receipt(service.execute(command(ASSIGN, product, null, first, 3)), ASSIGNED, 4);
        receipt(service(scope -> scope, writes).execute(assign), ASSIGNED, 1);
        assertThat(jdbc.sql("SELECT count(*) FROM category.lifecycle_operation WHERE product_id = :id")
                .param("id", product).query(Integer.class).single()).isEqualTo(4);
        assertThatThrownBy(() -> jdbc.sql("UPDATE category.lifecycle_operation SET revision = revision WHERE operation_id = :id")
                .param("id", assign.operation()).update()).hasMessageContaining("Category records are immutable");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM category.lifecycle_audit WHERE operation_id = :id")
                .param("id", assign.operation()).update()).hasMessageContaining("Category records are immutable");
    }

    @Test
    void denialPrecedesOwnerCallsAndMissingReferencesDoNotWrite() {
        var id = product();
        UUID category = root();
        var command = command(ASSIGN, id, null, category, 0);
        var owner = org.mockito.Mockito.mock(ProductReference.class);
        var persistence = org.mockito.Mockito.mock(Store.class);
        var substituted = java.util.List.of(
                new Scope("other", command.taxonomy(), ASSIGN, id, null, category, command.operation(), 0, null),
                new Scope("fixture", "other", ASSIGN, id, null, category, command.operation(), 0, null),
                new Scope("fixture", "CONTROLLED", RECLASSIFY, id, null, category, command.operation(), 0, null),
                new Scope("fixture", "CONTROLLED", ASSIGN, "other", null, category, command.operation(), 0, null),
                new Scope("fixture", "CONTROLLED", ASSIGN, id, UUID.randomUUID(), category, command.operation(), 0, null),
                new Scope("fixture", "CONTROLLED", ASSIGN, id, null, UUID.randomUUID(), command.operation(), 0, null),
                new Scope("fixture", "CONTROLLED", ASSIGN, id, null, category, UUID.randomUUID(), 0, null),
                new Scope("fixture", "CONTROLLED", ASSIGN, id, null, category, command.operation(), 1, null));
        var denied = new CategoryLifecycleOperations(scope -> null, owner, persistence, reads, writes);
        assertThat(denied.execute(command)).isEqualTo(DENIED);
        for (var grant : substituted) {
            var mismatch = new CategoryLifecycleOperations(scope -> grant, owner, persistence, reads, writes);
            assertThat(mismatch.execute(command)).isEqualTo(DENIED);
        }
        org.mockito.Mockito.verifyNoInteractions(owner, persistence);
        var service = service(scope -> scope, writes);
        assertThat(service.execute(command(ASSIGN, id, null, UUID.randomUUID(), 0))).isEqualTo(NOT_FOUND);
        assertThat(service.execute(command(ASSIGN, "unknown-product", null, category, 0))).isEqualTo(NOT_FOUND);
        assertThat(service.execute(command(ASSIGN, "invalid product", null, category, 0))).isEqualTo(INVALID_INPUT);
        assertThat(count(command.operation())).isZero();
    }

    @Test
    void competingWritesAndOriginalReplayDoNotDuplicateRevision() throws Exception {
        String id = product();
        var a = command(ASSIGN, id, null, root(), 0);
        var b = command(ASSIGN, id, null, root(), 0);
        var launch = new CountDownLatch(1);
        var service = service(scope -> scope, writes);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> { launch.await(); return service.execute(a); });
            var second = pool.submit(() -> { launch.await(); return service.execute(b); });
            launch.countDown();
            Outcome one = first.get(5, TimeUnit.SECONDS);
            Outcome two = second.get(5, TimeUnit.SECONDS);
            assertThat(one instanceof Receipt ? two : one).isEqualTo(CONFLICT);
            var winning = one instanceof Receipt ? a : b;
            receipt(service.execute(winning), ASSIGNED, 1);
            assertThat(service.execute(new Scope(winning.principal(), "CONTROLLED", ASSIGN, id, null,
                    winning == a ? b.target() : a.target(), winning.operation(), 0, null))).isEqualTo(CONFLICT);
            assertThat(count(winning.operation())).isOne();
        }
    }

    @Test
    void confirmedRollbackAndLostCommitAcknowledgementRemainDistinct() {
        var request = command(ASSIGN, product(), null, root(), 0);
        var rollback = new TransactionTemplate(new DataSourceTransactionManager(source)) {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> callback) {
                return super.execute(status -> {
                    callback.doInTransaction(status);
                    throw new IllegalStateException("fixture failure after append");
                });
            }
        };
        assertThat(service(scope -> scope, rollback).execute(request)).isEqualTo(UNAVAILABLE);
        assertThat(count(request.operation())).isZero();
        assertThat(service(scope -> scope, writes).reconcile(request)).isEqualTo(UNCERTAIN);

        var acknowledgementLoss = new TransactionTemplate(new DataSourceTransactionManager(source) {
            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                super.doCommit(status);
                throw new TransactionSystemException("fixture lost commit acknowledgement");
            }
        });
        assertThat(service(scope -> scope, acknowledgementLoss).execute(request)).isEqualTo(UNCERTAIN);
        assertThat(count(request.operation())).isOne();
        assertThat(service(scope -> null, writes).execute(request)).isEqualTo(DENIED);
        receipt(service(scope -> scope, writes).reconcile(request), ASSIGNED, 1);
        receipt(service(scope -> scope, writes).execute(request), ASSIGNED, 1);
        assertThat(count(request.operation())).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM category.lifecycle_audit WHERE operation_id = :id")
                .param("id", request.operation()).query(Integer.class).single()).isOne();
    }

    @Test
    void timedOutReadersHoldBothPermitsUntilTheirWorkersActuallyTerminate() throws Exception {
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var controlled = new CategoryLifecycleOperations(scope -> {
            calls.incrementAndGet();
            entered.countDown();
            boolean interrupted = false;
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (InterruptedException cancelled) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            return scope;
        }, CategoryLifecycleIntegrationTest::evidence, new PostgresCategoryLifecycleStore(source), reads, writes);

        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> controlled.execute(observe(OBSERVE_ROOTS, null)));
            var second = pool.submit(() -> controlled.execute(observe(OBSERVE_ROOTS, null)));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(UNAVAILABLE);
                assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(UNAVAILABLE);
                assertThat(controlled.execute(observe(OBSERVE_ROOTS, null))).isEqualTo(UNAVAILABLE);
                assertThat(calls).hasValue(2);
            } finally {
                release.countDown();
            }
        }
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(2)).untilAsserted(() ->
                assertThat(controlled.execute(observe(OBSERVE_ROOTS, null))).isInstanceOf(Roots.class));
    }

    @Test
    void recordsObservedProductFactsBeforeOwnerWriteAndUsesCurrentFactsForFreshOperations() {
        String product = product();
        UUID first = root();
        UUID second = root();
        var observed = new AtomicInteger();
        var coordinated = new CategoryLifecycleOperations(scope -> scope, (id, deadline) -> {
            var result = evidence(id, deadline);
            if (observed.getAndIncrement() == 0) {
                var productStore = new com.enterprise.fashion.ecommerce.product.adapter.out.persistence.PostgresProductPersistenceAdapter(
                        org.mockito.Mockito.mock(org.springframework.data.jdbc.core.JdbcAggregateTemplate.class), jdbc);
                Boolean published = writes.execute(status -> productStore.updateLifecycle(new ProductId(id),
                        new com.enterprise.fashion.ecommerce.product.domain.model.ProductRevision(REVISION),
                        com.enterprise.fashion.ecommerce.product.domain.model.ProductLifecycle.DRAFT,
                        com.enterprise.fashion.ecommerce.product.domain.model.ProductLifecycle.PUBLISHED));
                assertThat(published).isTrue();
            }
            return result;
        }, new PostgresCategoryLifecycleStore(source), reads, writes);
        Scope assign = command(ASSIGN, product, null, first, 0);
        receipt(coordinated.execute(assign), ASSIGNED, 1);
        assertThat(jdbc.sql("SELECT product_lifecycle FROM category.lifecycle_operation WHERE operation_id = :id")
                .param("id", assign.operation()).query(String.class).single()).isEqualTo("DRAFT");
        assertThat(evidence(product, deadline())).isEqualTo(
                new ProductEvidence(ProductStatus.PRESENT, product, ProductLifecycle.PUBLISHED, REVISION));
        jdbc.sql("UPDATE product.product SET lifecycle = 'ARCHIVED' WHERE product_id = :id")
                .param("id", product).update();
        assertThat(coordinated.execute(command(RECLASSIFY, product, first, second, 1))).isEqualTo(INELIGIBLE);
        receipt(coordinated.execute(command(UNCLASSIFY, product, first, null, 1)), UNCLASSIFIED, 2);
        assertThat(observed).hasValue(3);
    }

    @Test
    void withdrawalAndAssignmentCanConvergeInEitherDurableOrder() throws Exception {
        for (boolean withdrawalFirst : java.util.List.of(true, false)) {
            String id = product();
            UUID category = root();
            var normal = service(scope -> scope, writes);
            receipt(normal.execute(command(ENABLE, null, null, category, 0)), ENABLED, 1);
            Scope withdrawal = command(WITHDRAW, null, null, category, 1);
            Scope assign = command(ASSIGN, id, null, category, 0);
            var winner = withdrawalFirst ? withdrawal : assign;
            var loser = withdrawalFirst ? assign : withdrawal;
            var locked = new CountDownLatch(1);
            var competing = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var holdLock = new TransactionTemplate(new DataSourceTransactionManager(source)) {
                @Override
                public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                    return super.execute(status -> {
                        T value = action.doInTransaction(status);
                        locked.countDown();
                        try {
                            if (!release.await(350, TimeUnit.MILLISECONDS)) throw new AssertionError("fixture barrier");
                        } catch (InterruptedException cancelled) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(cancelled);
                        }
                        return value;
                    });
                }
            };
            var first = service(scope -> scope, holdLock);
            var second = service(scope -> {
                competing.countDown();
                return scope;
            }, writes);
            try (var executor = Executors.newFixedThreadPool(2)) {
                var firstResult = executor.submit(() -> first.execute(winner));
                try {
                    assertThat(locked.await(2, TimeUnit.SECONDS)).isTrue();
                    var secondResult = executor.submit(() -> second.execute(loser));
                    assertThat(competing.await(2, TimeUnit.SECONDS)).isTrue();
                    release.countDown();
                    receipt(firstResult.get(2, TimeUnit.SECONDS), CategoryLifecycleOperations.success(winner.action()), withdrawalFirst ? 2 : 1);
                    receipt(secondResult.get(2, TimeUnit.SECONDS), CategoryLifecycleOperations.success(loser.action()), withdrawalFirst ? 1 : 2);
                } finally {
                    release.countDown();
                }
            }
            assertThat(normal.execute(observe(OBSERVE_MEMBERSHIP, id))).isEqualTo(new Membership(category, 1));
            assertThat(normal.execute(observe(OBSERVE_ROOTS, null))).isInstanceOfSatisfying(Roots.class,
                    roots -> assertThat(roots.items()).extracting(Root::id).doesNotContain(category));
        }
    }

    @Test
    void unconfirmedCleanupQuarantinesAdmissionCapacity() {
        var calls = new AtomicInteger();
        var controlled = new CategoryLifecycleOperations(scope -> scope, (id, deadline) -> {
            calls.incrementAndGet();
            throw new CategoryLifecycleOperations.CleanupUnconfirmed();
        }, new PostgresCategoryLifecycleStore(source), reads, writes);
        Scope observation = observe(OBSERVE_MEMBERSHIP, "fixture");
        assertThat(controlled.execute(observation)).isEqualTo(UNAVAILABLE);
        assertThat(controlled.execute(observation)).isEqualTo(UNAVAILABLE);
        assertThat(controlled.execute(observation)).isEqualTo(UNAVAILABLE);
        assertThat(calls).hasValue(2);
    }

    @Test
    void rootNavigationReturnsAllOneHundredThenRejectsOverflowWithoutPartialResults() {
        // Independent database keeps the maximum population out of the other qualification cases.
        jdbc.sql("CREATE DATABASE category_navigation_density").update();
        var config = new HikariConfig();
        config.setJdbcUrl(POSTGRESQL.getJdbcUrl().replace("/" + POSTGRESQL.getDatabaseName(),
                "/category_navigation_density"));
        config.setUsername(POSTGRESQL.getUsername());
        config.setPassword(POSTGRESQL.getPassword());
        try (var isolated = new HikariDataSource(config)) {
            Flyway.configure().dataSource(isolated).load().migrate();
            var db = JdbcClient.create(isolated);
            var tx = new TransactionTemplate(new DataSourceTransactionManager(isolated));
            seedEnabledRoots(db, tx, 1, 100);
            var service = new CategoryLifecycleOperations(scope -> scope, (id, deadline) -> {
                throw new AssertionError("Navigation cannot look up a Product");
            }, new PostgresCategoryLifecycleStore(isolated), tx, tx);
            assertThat(service.execute(observe(OBSERVE_ROOTS, null))).isInstanceOfSatisfying(Roots.class,
                    roots -> assertThat(roots.items()).extracting(Root::label).containsExactlyElementsOf(
                            java.util.stream.IntStream.rangeClosed(1, 100)
                                    .mapToObj(number -> "Root %03d".formatted(number)).toList()));
            seedEnabledRoots(db, tx, 101, 101);
            assertThat(service.execute(observe(OBSERVE_ROOTS, null))).isEqualTo(UNAVAILABLE);
        }
    }

    private static void seedEnabledRoots(JdbcClient db, TransactionTemplate tx, int first, int last) {
        tx.executeWithoutResult(status -> {
            db.sql("""
                    CREATE TEMP TABLE root_seed ON COMMIT DROP AS SELECT gen_random_uuid() AS category_id,
                        gen_random_uuid() AS creation_id, gen_random_uuid() AS enable_id,
                        'Root ' || lpad(number::text, 3, '0') AS label
                    FROM generate_series(:first, :last) AS number
                    """).param("first", first).param("last", last).update();
            db.sql("""
                    INSERT INTO category.category
                        (category_id, display_label, comparison_key, placement, lifecycle, revision)
                    SELECT category_id, label, lower(label), 'ROOT', 'CREATED', 1 FROM root_seed
                    """).update();
            db.sql("""
                    INSERT INTO category.category_operation
                        (operation_id, category_id, taxonomy_scope, principal_reference, display_label, comparison_key)
                    SELECT creation_id, category_id, 'CONTROLLED', 'fixture', label, lower(label) FROM root_seed
                    """).update();
            db.sql("""
                    INSERT INTO category.category_audit
                        (category_id, operation_id, action, principal_reference, outcome, recorded_at)
                    SELECT o.category_id, o.operation_id, 'CREATE_CATEGORY', 'fixture', 'CREATED', o.created_at
                    FROM root_seed s JOIN category.category_operation o ON o.operation_id = s.creation_id
                    """).update();
            db.sql("""
                    INSERT INTO category.lifecycle_operation
                        (operation_id, principal_reference, action, target_category, expected_revision, revision)
                    SELECT enable_id, 'fixture', 'ENABLE', category_id, 0, 1 FROM root_seed
                    """).update();
            db.sql("""
                    INSERT INTO category.lifecycle_audit (operation_id, outcome)
                    SELECT enable_id, 'ENABLED' FROM root_seed
                    """).update();
        });
    }

    @Test
    void postgresLockBudgetFailsWithoutDurableEffectsAndAllowsOriginalRetry() throws Exception {
        Scope command = command(ASSIGN, product(), null, root(), 0);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var service = service(scope -> scope, writes);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var holder = executor.submit(() -> writes.executeWithoutResult(status -> {
                jdbc.sql("SELECT singleton FROM category.lifecycle_lock WHERE singleton FOR UPDATE")
                        .query(Boolean.class).single();
                locked.countDown();
                try {
                    if (!release.await(3, TimeUnit.SECONDS)) throw new AssertionError("fixture lock release");
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(cancelled);
                }
            }));
            try {
                assertThat(locked.await(2, TimeUnit.SECONDS)).isTrue();
                assertThat(service.execute(command)).isEqualTo(UNAVAILABLE);
                assertThat(count(command.operation())).isZero();
            } finally {
                release.countDown();
            }
            holder.get(3, TimeUnit.SECONDS);
        }
        receipt(service.execute(command), ASSIGNED, 1);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"outcome", "revision"})
    void corruptReceiptProjectionIsUnavailableDuringReconciliation(String field) {
        Scope original = command(ASSIGN, product(), null, root(), 0);
        receipt(service(scope -> scope, writes).execute(original), ASSIGNED, 1);
        var projected = new CategoryJdbcObservation(source, sql -> {
            if (!sql.contains("SELECT o.*, a.outcome")) return sql;
            return field.equals("outcome")
                    ? sql.replace("a.outcome", "'WITHDRAWN' AS outcome")
                    : sql.replace("o.*,", "o.revision + 1 AS revision, o.*,");
        }, (sql, method) -> {});
        var corrected = new CategoryLifecycleOperations(scope -> scope, CategoryLifecycleIntegrationTest::evidence,
                new PostgresCategoryLifecycleStore(jdbc, projected), reads, writes);
        assertThat(corrected.reconcile(original)).isEqualTo(UNAVAILABLE);
        receipt(service(scope -> scope, writes).reconcile(original), ASSIGNED, 1);
        receipt(service(scope -> scope, writes).execute(original), ASSIGNED, 1);
        assertThat(jdbc.sql("SELECT count(*) FROM category.lifecycle_operation WHERE product_id = :id")
                .param("id", original.productId()).query(Integer.class).single()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM category.lifecycle_audit WHERE operation_id = :id")
                .param("id", original.operation()).query(Integer.class).single()).isOne();
    }

    @Test
    void batchIncludesExactPositiveAndNegativeRevisionsAndWithdrawalInRequestOrder() {
        UUID target = root();
        UUID other = root();
        String first = product(), second = product(), third = product(), fourth = product();
        var service = service(scope -> scope, writes);
        receipt(service.execute(command(ENABLE, null, null, target, 0)), ENABLED, 1);
        receipt(service.execute(command(ASSIGN, first, null, target, 0)), ASSIGNED, 1);
        receipt(service.execute(command(ASSIGN, second, null, target, 0)), ASSIGNED, 1);
        receipt(service.execute(command(ASSIGN, third, null, other, 0)), ASSIGNED, 1);
        var request = batch(target, java.util.List.of(first, second, third, fourth));
        var observer = batchObserver(new PostgresCategoryLifecycleStore(source), request);
        assertThat(observer.observeBatch(request)).isEqualTo(new BatchEvidence(
                new NavigationEvidence(target, NavigationState.ENABLED, 1), java.util.List.of(
                        new MembershipEvidence(first, target, 1), new MembershipEvidence(second, target, 1),
                        new MembershipEvidence(third, other, 1), new MembershipEvidence(fourth, null, 0))));
        receipt(service.execute(command(WITHDRAW, null, null, target, 1)), WITHDRAWN, 2);
        receipt(service.execute(command(UNCLASSIFY, second, target, null, 1)), UNCLASSIFIED, 2);
        assertThat(observer.observeBatch(request)).isEqualTo(new BatchEvidence(
                new NavigationEvidence(target, NavigationState.WITHDRAWN, 2), java.util.List.of(
                        new MembershipEvidence(first, target, 1), new MembershipEvidence(second, null, 2),
                        new MembershipEvidence(third, other, 1), new MembershipEvidence(fourth, null, 0))));
    }

    @Test
    void batchObservesOneCommittedSnapshotAcrossConcurrentMutation() {
        UUID target = root();
        String product = product();
        var request = batch(target, java.util.List.of(product));
        var store = org.mockito.Mockito.spy(new PostgresCategoryLifecycleStore(source));
        var service = service(scope -> scope, writes);
        var firstRead = new java.util.concurrent.atomic.AtomicBoolean(true);
        org.mockito.Mockito.doAnswer(call -> {
            if (!firstRead.getAndSet(false)) return call.callRealMethod();
            // Establish the owner's repeatable-read snapshot, then commit independent mutations.
            jdbc.sql("SELECT pg_current_snapshot()::text").query(String.class).single();
            try (var executor = Executors.newSingleThreadExecutor()) {
                executor.submit(() -> {
                    receipt(service.execute(command(ENABLE, null, null, target, 0)), ENABLED, 1);
                    receipt(service.execute(command(ASSIGN, product, null, target, 0)), ASSIGNED, 1);
                }).get(2, TimeUnit.SECONDS);
            }
            return call.callRealMethod();
        }).when(store).batch(org.mockito.ArgumentMatchers.eq(request), org.mockito.ArgumentMatchers.anyLong());
        var observer = batchObserver(store, request);
        assertThat(observer.observeBatch(request)).isEqualTo(new BatchEvidence(
                new NavigationEvidence(target, NavigationState.NOT_ENABLED, 0),
                java.util.List.of(new MembershipEvidence(product, null, 0))));
        assertThat(observer.observeBatch(request)).isEqualTo(new BatchEvidence(
                new NavigationEvidence(target, NavigationState.ENABLED, 1),
                java.util.List.of(new MembershipEvidence(product, target, 1))));
        receipt(service.execute(command(WITHDRAW, null, null, target, 1)), WITHDRAWN, 2);
    }

    @Test
    void batchValidatesSizeDistinctSubjectsAndExactGrantBeforeAnyStoreAccess() {
        UUID target = root();
        var ids = java.util.stream.IntStream.range(0, 100).mapToObj(i -> "bounded-" + i).toList();
        var request = batch(target, ids);
        var observer = batchObserver(new PostgresCategoryLifecycleStore(source), request);
        assertThat(observer.observeBatch(request)).isInstanceOfSatisfying(BatchEvidence.class, result -> {
            assertThat(result.navigation()).isEqualTo(new NavigationEvidence(target, NavigationState.NOT_ENABLED, 0));
            assertThat(result.memberships()).containsExactlyElementsOf(ids.stream()
                    .map(id -> new MembershipEvidence(id, null, 0)).toList());
        });
        var protectedStore = org.mockito.Mockito.mock(Store.class);
        var invalid = batchObserver(protectedStore, request);
        var overflow = new java.util.ArrayList<>(ids);
        overflow.add("extra");
        for (var rejected : java.util.List.of(batch(target, overflow), batch(target, java.util.List.of("a", "a")),
                batch(target, java.util.List.of("invalid id")), batch(new UUID(0, 0), ids),
                batch(target, java.util.Collections.singletonList(null)))) {
            assertThat(invalid.observeBatch(rejected)).isEqualTo(INVALID_INPUT);
        }
        assertThat(batchObserver(protectedStore, null).observeBatch(request)).isEqualTo(DENIED);
        assertThat(batchObserver(protectedStore, batch(UUID.randomUUID(), ids)).observeBatch(request)).isEqualTo(DENIED);
        assertThat(batchObserver(protectedStore, batch(target, ids.reversed())).observeBatch(request)).isEqualTo(DENIED);
        assertThat(batchObserver(protectedStore, new BatchRequest("other", "CONTROLLED",
                OBSERVE_BATCH, request.purpose(), target, ids)).observeBatch(request)).isEqualTo(DENIED);
        assertThat(batchObserver(protectedStore, new BatchRequest(request.principal(), "CONTROLLED",
                OBSERVE_BATCH, "OTHER_PURPOSE", target, ids)).observeBatch(request)).isEqualTo(DENIED);
        assertThat(batchObserver(protectedStore, new BatchRequest(request.principal(), "CONTROLLED",
                OBSERVE_ROOTS, request.purpose(), target, ids)).observeBatch(request)).isEqualTo(DENIED);
        org.mockito.Mockito.verifyNoInteractions(protectedStore);
    }

    @Test
    void batchRejectsIncompleteAndContradictoryProjectionsAndQuarantinesUnknownCleanup() {
        var request = batch(UUID.randomUUID(), java.util.List.of("first", "second"));
        var store = org.mockito.Mockito.mock(Store.class);
        var nav = new NavigationEvidence(request.categoryId(), NavigationState.NOT_FOUND, 0);
        var first = new MembershipEvidence("first", null, 0);
        var second = new MembershipEvidence("second", null, 0);
        var invalid = java.util.List.of(new BatchEvidence(nav, java.util.List.of(first)),
                new BatchEvidence(nav, java.util.List.of(first, first)),
                new BatchEvidence(nav, java.util.List.of(first, new MembershipEvidence("second", request.categoryId(), 1))),
                new BatchEvidence(new NavigationEvidence(request.categoryId(), NavigationState.WITHDRAWN, 1),
                        java.util.List.of(first, second)));
        for (var result : invalid) {
            org.mockito.Mockito.when(store.batch(org.mockito.ArgumentMatchers.eq(request),
                    org.mockito.ArgumentMatchers.anyLong())).thenReturn(result);
            assertThat(batchObserver(store, request).observeBatch(request)).isEqualTo(UNAVAILABLE);
        }
        var noAcknowledgement = new TransactionTemplate(new DataSourceTransactionManager(source) {
            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                super.doCommit(status);
                throw new TransactionSystemException("fixture lost batch transaction completion");
            }
        });
        var calls = new AtomicInteger();
        org.mockito.Mockito.when(store.batch(org.mockito.ArgumentMatchers.eq(request),
                org.mockito.ArgumentMatchers.anyLong())).thenAnswer(call -> {
            calls.incrementAndGet();
            return new BatchEvidence(nav, java.util.List.of(first, second));
        });
        var observer = new CategoryLifecycleOperations(batchAuthority(request), CategoryLifecycleIntegrationTest::evidence,
                store, noAcknowledgement, writes);
        for (int i = 0; i < 3; i++) assertThat(observer.observeBatch(request)).isEqualTo(UNAVAILABLE);
        assertThat(calls).hasValue(2);
    }

    @Test
    void authorizedEmptyBatchObservesNavigationAcrossTransitions() {
        UUID target = root();
        BatchRequest empty = batch(target, java.util.List.of());
        var observer = batchObserver(new PostgresCategoryLifecycleStore(source), empty);
        var lifecycle = service(scope -> scope, writes);
        assertThat(observer.observeBatch(empty)).isEqualTo(new BatchEvidence(
                new NavigationEvidence(target, NavigationState.NOT_ENABLED, 0), java.util.List.of()));
        receipt(lifecycle.execute(command(ENABLE, null, null, target, 0)), ENABLED, 1);
        assertThat(observer.observeBatch(empty)).isEqualTo(new BatchEvidence(
                new NavigationEvidence(target, NavigationState.ENABLED, 1), java.util.List.of()));
        receipt(lifecycle.execute(command(WITHDRAW, null, null, target, 1)), WITHDRAWN, 2);
        assertThat(observer.observeBatch(empty)).isEqualTo(new BatchEvidence(
                new NavigationEvidence(target, NavigationState.WITHDRAWN, 2), java.util.List.of()));
    }

    @Test
    void emptyBatchRequiresExactAuthorizationAndCompleteNavigationEvidence() {
        UUID target = root();
        BatchRequest empty = batch(target, java.util.List.of());
        var store = org.mockito.Mockito.mock(Store.class);
        assertThat(batchObserver(store, null).observeBatch(empty)).isEqualTo(DENIED);
        assertThat(batchObserver(store, batch(target, java.util.List.of("extra"))).observeBatch(empty)).isEqualTo(DENIED);
        assertThat(batchObserver(store, batch(UUID.randomUUID(), java.util.List.of())).observeBatch(empty)).isEqualTo(DENIED);
        org.mockito.Mockito.verifyNoInteractions(store);

        var observer = batchObserver(store, empty);
        assertThat(observer.observeBatch(empty)).isEqualTo(UNAVAILABLE);
        org.mockito.Mockito.when(store.batch(org.mockito.ArgumentMatchers.eq(empty), org.mockito.ArgumentMatchers.anyLong()))
                .thenReturn(new BatchEvidence(new NavigationEvidence(target, NavigationState.WITHDRAWN, 1), java.util.List.of()));
        assertThat(observer.observeBatch(empty)).isEqualTo(UNAVAILABLE);
    }

    private static BatchRequest batch(UUID target, java.util.List<String> ids) {
        return new BatchRequest("fixture", "CONTROLLED", OBSERVE_BATCH, "FIXTURE_REVIEW", target, ids);
    }

    private static Authority batchAuthority(BatchRequest granted) {
        return new Authority() {
            @Override public Scope authorize(Scope scope) { return scope; }
            @Override public BatchRequest authorizeBatch(BatchRequest request) { return granted; }
        };
    }

    private static CategoryLifecycleOperations batchObserver(Store store, BatchRequest granted) {
        return new CategoryLifecycleOperations(batchAuthority(granted), (id, deadline) -> {
            throw new AssertionError("Category batch cannot read Product");
        }, store, reads, writes);
    }

    private static int count(UUID operation) {
        return jdbc.sql("SELECT count(*) FROM category.lifecycle_operation WHERE operation_id = :id")
                .param("id", operation).query(Integer.class).single();
    }

    private static CategoryLifecycleOperations service(Authority authority, TransactionTemplate transaction) {
        return new CategoryLifecycleOperations(authority, CategoryLifecycleIntegrationTest::evidence,
                new PostgresCategoryLifecycleStore(source), reads, transaction);
    }

    private static ObserveClassificationProductReference observer() {
        return new ObserveClassificationProductReference(
                request -> new ObserveClassificationProductReference.Grant(request.caller(), request.purpose(), request.product()),
                reads, jdbc);
    }

    private static ProductEvidence evidence(String id, long deadline) {
        ObserveClassificationProductReference.Outcome observed;
        try {
            observed = observer().observe(referenceRequest(id), deadline);
        } catch (ObserveClassificationProductReference.CleanupUnconfirmed uncertain) {
            throw new CategoryLifecycleOperations.CleanupUnconfirmed();
        }
        return switch (observed) {
            case ObserveClassificationProductReference.Reference ref -> new ProductEvidence(
                    ProductStatus.PRESENT, ref.id().value(), ProductLifecycle.valueOf(ref.lifecycle().name()), ref.revision().value());
            case ObserveClassificationProductReference.Failure failure -> new ProductEvidence(switch (failure) {
                case NOT_FOUND -> ProductStatus.NOT_FOUND;
                case DENIED -> ProductStatus.DENIED;
                default -> ProductStatus.UNAVAILABLE;
            }, id, null, null);
        };
    }

    private static ObserveClassificationProductReference.Request referenceRequest(String id) {
        return new ObserveClassificationProductReference.Request("fixture-category-boundary",
                ObserveClassificationProductReference.Purpose.CATEGORY_CLASSIFICATION, new ProductId(id));
    }

    private static String product() {
        String id = "category-fixture-" + UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO product.product
                    (product_id, lifecycle, family, attribute_standard_version, size_applicable, colour_applicable, representation_revision)
                VALUES (:id, 'DRAFT', 'Apparel', '1.0.0', true, true, :revision)
                """).param("id", id).param("revision", REVISION).update();
        return id;
    }

    private static UUID root() {
        UUID id = UUID.randomUUID();
        var create = new CreateCategory(TestCategoryAuthorizationAdapter.grantAll("fixture"),
                new PostgresCategoryPersistenceAdapter(jdbc), writes, reads);
        assertThat(create.execute(CreateCategory.CreateCategoryRequest.of("fixture", UUID.randomUUID(),
                new CategoryId(id), CategoryLabel.prepare("Root " + id)))).isInstanceOf(CreateCategoryOutcome.Created.class);
        return id;
    }

    private static Scope command(Action action, String product, UUID source, UUID target, long expected) {
        return new Scope("fixture", "CONTROLLED", action, product, source, target, UUID.randomUUID(), expected, null);
    }

    private static Scope observe(Action action, String product) {
        return new Scope("fixture", "CONTROLLED", action, product, null, null, null, 0, "FIXTURE_REVIEW");
    }

    private static long deadline() {
        return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(450);
    }

    private static void receipt(Outcome actual, Code code, long revision) {
        assertThat(actual).isInstanceOfSatisfying(Receipt.class, receipt -> {
            assertThat(receipt.outcome()).isEqualTo(code);
            assertThat(receipt.revision()).isEqualTo(revision);
        });
    }
}
