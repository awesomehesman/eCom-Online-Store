package com.enterprise.fashion.ecommerce.pricing.adapter.out.persistence;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.*;
import com.enterprise.fashion.ecommerce.pricing.application.query.ObserveSearchBasePrices;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Currency;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Money;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.MAX_MATCHED_ROWS;
import static com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.MAX_OBSERVATIONS;
import static com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.MAX_RESULT_BYTES;
import static com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.MAX_SUBJECTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@Testcontainers
class BoundedSearchPriceEvidenceIntegrationTest {
    @Container @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    @Autowired PostgresBasePricePersistenceAdapter adapter;
    @Autowired PlatformTransactionManager manager;
    @Autowired JdbcClient client;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired ApplicationContext context;

    @Test
    void provesExactCurrentMissingWithdrawnAndWrongProductWithNoRuntimeWiring() {
        var current = subject();
        var unpriced = subject();
        var withdrawn = subject();
        var revisions = initialize(List.of(current, withdrawn), "123456789012345678901234567890.123456789012345678901234567890");
        var withdrawal = advance(withdrawn, revisions.get(1), Action.WITHDRAW, null);
        var mixed = observe(List.of(withdrawn, unpriced, current));
        assertThat(mixed.resolved()).isTrue();
        assertThat(mixed.entries()).containsExactly(
                new Entry(withdrawn, new Withdrawn(new Head(withdrawal, Action.WITHDRAW))),
                new Entry(unpriced, new Missing()),
                new Entry(current, new Current(new Money(
                        new BigDecimal("123456789012345678901234567890.123456789012345678901234567890"), Currency.ZAR),
                        new Head(revisions.getFirst(), Action.INITIALIZE))));
        assertThat(mixed.accounting()).satisfies(a -> {
            assertThat(a.subjectObservations()).isEqualTo(3);
            assertThat(a.resultRows()).isEqualTo(3);
            assertThat(a.matchedRows()).isEqualTo(6);
            assertThat(a.projectedBytes()).isBetween(1, 3 * MAX_RESULT_BYTES);
        });
        var mismatch = new Subject(subject().productReference(), current.variantReference());
        assertThat(observe(List.of(mismatch)).entries()).containsExactly(new Entry(mismatch, new Unresolved()));
        assertThat(observe(List.of(mismatch)).resolved()).isFalse();
        assertThat(context.getBeansOfType(SearchBasePriceEvidence.class)).isEmpty();
    }

    @Test
    void rejectsUnprovenContradictoryAndOversizedHeadsAndSchemaRejectsInvalidMoney() {
        var noAudit = subject();
        var badAudit = subject();
        var tooWide = subject();
        var tooPrecise = subject();
        var huge = subject();
        var legacy = subject();
        var badId = initialize(List.of(badAudit), "10").getFirst();
        initialize(List.of(tooWide), "1000000000000000000000000000000");
        initialize(List.of(tooPrecise), "0.0000000000000000000000000000001");
        initialize(List.of(huge), "9".repeat(8_192));
        var normalized = subject();
        initialize(List.of(normalized), "25." + "0".repeat(300));
        writes().executeWithoutResult(status -> {
            adapter.initialize(noAudit, UUID.randomUUID().toString(), new Money(BigDecimal.TEN, Currency.ZAR));
            adapter.initialize(legacy, "legacy", new Money(BigDecimal.TEN, Currency.ZAR));
        });
        assertThatThrownBy(() -> writes().executeWithoutResult(status -> {
            String revision = UUID.randomUUID().toString();
            var invalid = subject();
            jdbc.update("INSERT INTO pricing.base_price_subject VALUES (?, ?, ?)",
                    invalid.variantReference(), invalid.productReference(), revision);
            jdbc.update("""
                    INSERT INTO pricing.base_price_revision
                        (variant_reference,product_reference,revision,kind,amount,currency)
                    VALUES (?,?,?,'ASSIGN','NaN'::numeric,'ZAR')
                    """, invalid.variantReference(), invalid.productReference(), revision);
        })).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> writes().executeWithoutResult(status -> {
            String revision = UUID.randomUUID().toString();
            var invalid = subject();
            jdbc.update("INSERT INTO pricing.base_price_subject VALUES (?, ?, ?)",
                    invalid.variantReference(), invalid.productReference(), revision);
            jdbc.update("""
                    INSERT INTO pricing.base_price_revision
                        (variant_reference,product_reference,revision,kind,amount,currency)
                    VALUES (?,?,?,'ASSIGN',10,'USD')
                    """, invalid.variantReference(), invalid.productReference(), revision);
        })).isInstanceOf(DataAccessException.class);

        // Privileged negative fixture: the normal V21 trigger disallows this committed contradiction.
        changeAuditAction(badId, "REPLACE");
        try {
            var unresolved = observe(List.of(noAudit, badAudit, tooWide, tooPrecise, huge, legacy));
            assertThat(unresolved.entries()).extracting(Entry::outcome).containsOnly(new Unresolved());
            assertThat(unresolved.resolved()).isFalse();
            assertThat(unresolved.accounting().projectedBytes()).isLessThan(6 * MAX_RESULT_BYTES);
            assertThat(observe(List.of(normalized)).entries().getFirst().outcome())
                    .isInstanceOfSatisfying(Current.class, price -> assertThat(price.money().amount().toPlainString())
                            .isEqualTo("25"));
        } finally {
            changeAuditAction(badId, "INITIALIZE");
        }
    }

    @Test
    void rejectsMalformedDuplicateAndOverflowBeforeAdmittingAnyRead() {
        var api = api(adapter);
        var subject = subject();
        long expired = System.nanoTime() - 1;
        assertThat(api.observe(List.of(subject, subject), expired)).isInstanceOf(InvalidRequest.class);
        assertThat(api.observe(List.of(subject, new Subject("other-product", subject.variantReference())), expired))
                .isInstanceOf(InvalidRequest.class);
        assertThat(api.observe(Collections.singletonList(null), expired)).isInstanceOf(InvalidRequest.class);
        assertThatThrownBy(() -> new Subject("p", "space rejected")).isInstanceOf(IllegalArgumentException.class);
        assertThat(api.observe(Collections.nCopies(MAX_SUBJECTS + 1, subject), expired)).isInstanceOf(InvalidRequest.class);
        assertThat(api.observe(List.of(subject), expired)).isInstanceOf(Unavailable.class);
    }

    @Test
    void observesReplacementMissingToAssignedAndWithdrawalAcrossCommittedBatches() {
        var existing = subject();
        var previouslyMissing = subject();
        var start = initialize(List.of(existing), "20").getFirst();
        var before = observe(List.of(existing, previouslyMissing));
        var replacement = advance(existing, start, Action.REPLACE, "20");
        var assignment = initialize(List.of(previouslyMissing), "30").getFirst();
        var after = observe(List.of(existing, previouslyMissing));
        assertThat(before.entries()).extracting(Entry::outcome)
                .containsExactly(new Current(money("20"), new Head(start, Action.INITIALIZE)), new Missing());
        assertThat(after.entries()).extracting(Entry::outcome)
                .containsExactly(new Current(money("20"), new Head(replacement, Action.REPLACE)),
                        new Current(money("30"), new Head(assignment, Action.INITIALIZE)));
        var withdrawal = advance(existing, replacement, Action.WITHDRAW, null);
        assertThat(observe(List.of(existing)).entries()).containsExactly(
                new Entry(existing, new Withdrawn(new Head(withdrawal, Action.WITHDRAW))));
    }

    @Test
    void oneBatchUsesTheOriginalPostgresSnapshotWhileAnotherTransactionReplacesTheHead() throws Exception {
        var first = subject();
        var missing = subject();
        var old = initialize(List.of(first), "12").getFirst();
        var snapshotTaken = new CountDownLatch(1);
        var writesCommitted = new CountDownLatch(1);
        var paused = new PostgresBasePricePersistenceAdapter(client) {
            @Override JdbcClient.StatementSpec searchStatement(String sql, List<Subject> subjects) {
                assertThat(jdbc.queryForObject("SELECT head_revision FROM pricing.base_price_subject WHERE variant_reference=?",
                        String.class, first.variantReference())).isEqualTo(old.toString());
                snapshotTaken.countDown();
                await(writesCommitted);
                return super.searchStatement(sql, subjects);
            }
        };
        try (var worker = Executors.newSingleThreadExecutor()) {
            var observed = worker.submit(() -> api(paused).observe(List.of(first, missing), deadline()));
            try {
                await(snapshotTaken);
                advance(first, old, Action.REPLACE, "14");
                initialize(List.of(missing), "16");
            } finally {
                writesCommitted.countDown();
            }
            assertThat(batch(observed.get(5, TimeUnit.SECONDS)).entries()).extracting(Entry::outcome)
                    .containsExactly(new Current(money("12"), new Head(old, Action.INITIALIZE)), new Missing());
        }
        assertThat(observe(List.of(first, missing)).entries()).allSatisfy(entry ->
                assertThat(entry.outcome()).isInstanceOf(Current.class));
    }

    @Test
    void cancelsActualStatementWithinSharedDeadlineAndReturnsOnlyAfterCleanup() throws Exception {
        var priced = subject();
        initialize(List.of(priced), "12");
        var backend = new AtomicInteger();
        var cancellationState = new java.util.concurrent.atomic.AtomicReference<String>();
        var blocked = new PostgresBasePricePersistenceAdapter(client) {
            @Override public List<SearchHeadRow> readSearchHeads(List<Subject> subjects, long deadline) {
                try {
                    return super.readSearchHeads(subjects, deadline);
                } catch (DataAccessException cancelled) {
                    if (cancelled.getMostSpecificCause() instanceof java.sql.SQLException failure) {
                        cancellationState.set(failure.getSQLState());
                    }
                    throw cancelled;
                }
            }

            @Override JdbcClient.StatementSpec searchStatement(String sql, List<Subject> subjects) {
                backend.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                return super.searchStatement("WITH delay AS MATERIALIZED (SELECT pg_sleep(2)) " +
                        sql.replace("WITH ORDINALITY AS q(product_ref, variant_ref, ordinal)",
                                "WITH ORDINALITY AS q(product_ref, variant_ref, ordinal) CROSS JOIN delay"), subjects);
            }
        };
        try (var worker = Executors.newSingleThreadExecutor()) {
            var outcome = worker.submit(() -> {
                var result = api(blocked).observe(List.of(priced), System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(200));
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return result;
            }).get(3, TimeUnit.SECONDS);
            assertThat(outcome).isInstanceOf(Unavailable.class);
        }
        assertThat(backend.get()).isPositive();
        assertThat(cancellationState.get()).isEqualTo("57014");
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM pg_stat_activity WHERE pid=? AND xact_start IS NOT NULL AND pid<>pg_backend_pid()
                """, Integer.class, backend.get())).isZero();
        assertThat(observe(List.of(priced)).resolved()).isTrue();
    }

    @Test
    void distinguishesLostDatabaseConnectionFromConfirmedCancellation() throws Exception {
        var priced = subject();
        initialize(List.of(priced), "12");
        var backend = new java.util.concurrent.CompletableFuture<Integer>();
        var disconnected = new CountDownLatch(1);
        var broken = new PostgresBasePricePersistenceAdapter(client) {
            @Override JdbcClient.StatementSpec searchStatement(String sql, List<Subject> subjects) {
                backend.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                await(disconnected);
                return super.searchStatement(sql, subjects);
            }
        };
        try (var worker = Executors.newSingleThreadExecutor()) {
            var outcome = worker.submit(() -> api(broken).observe(List.of(priced), deadline()));
            try {
                int pid = backend.get(3, TimeUnit.SECONDS);
                assertThat(jdbc.queryForObject("SELECT pg_terminate_backend(?)", Boolean.class, pid)).isTrue();
            } finally {
                disconnected.countDown();
            }
            assertThat(outcome.get(3, TimeUnit.SECONDS)).isInstanceOf(CleanupUnconfirmed.class);
        }
        assertThat(observe(List.of(priced)).resolved()).isTrue();
    }

    @Test
    void maximumBatchAndLongHistoryUseBoundedIndexedPlans() throws Exception {
        var subjects = new ArrayList<Subject>(MAX_SUBJECTS);
        for (int i = 0; i < MAX_SUBJECTS; i++) subjects.add(subject());
        var revisions = initialize(subjects, "1234.56789");
        var current = subjects.getFirst();
        writes().executeWithoutResult(status -> {
            UUID prior = revisions.getFirst();
            for (int i = 0; i < 128; i++) prior = advanceInTransaction(current, prior, Action.REPLACE, "45.67");
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pricing.base_price_revision WHERE variant_reference=?",
                Integer.class, current.variantReference())).isEqualTo(129);
        var withdrawn = subjects.get(1);
        advance(withdrawn, revisions.get(1), Action.WITHDRAW, null);
        jdbc.execute("ANALYZE pricing.base_price_subject");
        jdbc.execute("ANALYZE pricing.base_price_revision");
        jdbc.execute("ANALYZE pricing.base_price_operation_audit");

        explain("single", List.of(subjects.get(2)));
        explain("mixed", List.of(subjects.get(2), subject(), withdrawn));
        explain("maximum", subjects);
        explain("long_history", List.of(current));
        var maximum = observe(subjects);
        assertThat(maximum.entries()).hasSize(MAX_SUBJECTS);
        assertThat(maximum.resolved()).isTrue();
        assertThat(maximum.accounting().matchedRows()).isEqualTo(MAX_SUBJECTS * 3);
        assertThat(maximum.accounting().projectedBytes()).isLessThan(MAX_SUBJECTS * MAX_RESULT_BYTES);
        var second = observe(subjects);
        assertThat(second.entries()).isEqualTo(maximum.entries());
        assertThat(maximum.accounting().subjectObservations() + second.accounting().subjectObservations())
                .isEqualTo(MAX_OBSERVATIONS);
        assertThat(maximum.accounting().matchedRows() + second.accounting().matchedRows()).isEqualTo(MAX_MATCHED_ROWS);
        System.out.printf("PRICE-02B maximum batch accounting %s; second %s%n", maximum.accounting(), second.accounting());
    }

    private void explain(String caseName, List<Subject> subjects) throws Exception {
        String raw = adapter.searchStatement("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) "
                + PostgresBasePricePersistenceAdapter.SEARCH_HEADS, subjects).query(String.class).single();
        JsonNode analyzed = json.readTree(raw).get(0);
        System.out.printf("PRICE-02B PLAN %s %s%n", caseName, analyzed.toString());
        JsonNode plan = analyzed.path("Plan");
        assertThat(plan.path("Actual Rows").asInt()).isEqualTo(subjects.size());
        assertThat(plan.findValuesAsText("Index Name")).contains(
                "base_price_revision_pkey", "base_price_operation_audit_pkey");
        assertThat(plan.findValuesAsText("Index Cond")).anySatisfy(condition ->
                assertThat(condition).contains("variant_reference", "revision >="));
        assertThat(plan.findValuesAsText("Node Type")).doesNotContain("Seq Scan");
    }

    private void changeAuditAction(UUID operation, String action) {
        writes().executeWithoutResult(status -> {
            jdbc.execute("ALTER TABLE pricing.base_price_operation_audit DISABLE TRIGGER base_price_operation_audit_immutable");
            assertThat(jdbc.update("UPDATE pricing.base_price_operation_audit SET action=? WHERE operation_id=?",
                    action, operation)).isOne();
            jdbc.execute("ALTER TABLE pricing.base_price_operation_audit ENABLE TRIGGER base_price_operation_audit_immutable");
        });
    }

    private List<UUID> initialize(List<Subject> subjects, String amount) {
        return writes().execute(status -> {
            var revisions = new ArrayList<UUID>();
            var heads = new ArrayList<Object[]>();
            var values = new ArrayList<Object[]>();
            var audits = new ArrayList<Object[]>();
            for (var subject : subjects) {
                UUID operation = UUID.randomUUID();
                revisions.add(operation);
                heads.add(new Object[]{subject.variantReference(), subject.productReference(), operation.toString()});
                values.add(new Object[]{subject.variantReference(), subject.productReference(), operation.toString(),
                        null, "ASSIGN", new BigDecimal(amount)});
                audits.add(auditRow(subject, operation, Action.INITIALIZE));
            }
            jdbc.batchUpdate("INSERT INTO pricing.base_price_subject VALUES (?, ?, ?)", heads);
            jdbc.batchUpdate(INSERT_REVISION, values);
            jdbc.batchUpdate(INSERT_AUDIT, audits);
            return revisions;
        });
    }

    private UUID advance(Subject subject, UUID previous, Action action, String amount) {
        return writes().execute(status -> advanceInTransaction(subject, previous, action, amount));
    }

    private UUID advanceInTransaction(Subject subject, UUID previous, Action action, String amount) {
        UUID operation = UUID.randomUUID();
        if (action == Action.WITHDRAW) adapter.withdraw(subject, previous.toString(), operation.toString());
        else adapter.replace(subject, previous.toString(), operation.toString(), money(amount));
        jdbc.update(INSERT_AUDIT, auditRow(subject, operation, action));
        return operation;
    }

    private static final String INSERT_REVISION = """
            INSERT INTO pricing.base_price_revision
                (variant_reference,product_reference,revision,previous_revision,kind,amount,currency)
            VALUES (?,?,?,?,?,?,'ZAR')
            """;
    private static final String INSERT_AUDIT = """
            INSERT INTO pricing.base_price_operation_audit
                (operation_id,product_reference,variant_reference,action,revision,actor,
                 independent_approval_required,product_lifecycle,product_revision,correlation,
                 decision_reference,assignment_reference,assurance_reference)
            VALUES (?,?,?,?,?,?,false,'DRAFT','test-product-revision','pricing-search-test',
                    'test-decision','test-assignment','test-assurance')
            """;

    private static Object[] auditRow(Subject subject, UUID operation, Action action) {
        return new Object[]{operation, subject.productReference(), subject.variantReference(), action.name(),
                operation.toString(), UUID.randomUUID()};
    }

    private TransactionTemplate writes() {
        var tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx;
    }

    private ObserveSearchBasePrices api(PostgresBasePricePersistenceAdapter persistence) {
        return new ObserveSearchBasePrices(persistence, manager);
    }

    private Batch observe(List<Subject> subjects) { return batch(api(adapter).observe(subjects, deadline())); }

    private static Batch batch(Result result) {
        assertThat(result).isInstanceOf(Batch.class);
        return (Batch) result;
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static long deadline() { return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500); }
    private static Subject subject() { return new Subject("price-p-" + UUID.randomUUID(), "price-v-" + UUID.randomUUID()); }
    private static Money money(String amount) { return new Money(new BigDecimal(amount), Currency.ZAR); }
}
