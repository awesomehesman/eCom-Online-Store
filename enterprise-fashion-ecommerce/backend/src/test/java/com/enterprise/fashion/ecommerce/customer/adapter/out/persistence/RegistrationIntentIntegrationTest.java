package com.enterprise.fashion.ecommerce.customer.adapter.out.persistence;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import com.enterprise.fashion.ecommerce.customer.application.port.out.RegistrationIntentPersistencePort.Outcome;
import com.enterprise.fashion.ecommerce.customer.application.usecase.DurableRegistrationIntents;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent.IdempotencyKey;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent.ProtectedScope;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@Testcontainers
class RegistrationIntentIntegrationTest {
    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00.123456Z");

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    @Autowired DataSource dataSource;
    @Autowired Flyway flyway;

    private final ProtectedScope scope = new ProtectedScope(UUID.randomUUID());
    private final IdempotencyKey key = new IdempotencyKey(UUID.randomUUID());
    private final TestClock clock = new TestClock();

    @Test
    void exactReplayRetainsTheTypedIntentAndFixedDeadline() {
        var intents = intents();
        assertThat(intents.observe(scope, key)).isEqualTo(Outcome.Status.ABSENT);
        var accepted = ((Outcome.Accepted) intents.accept(scope, key)).intent();
        assertThat(accepted.id().value()).isNotNull();
        assertThat(accepted.acceptedAt()).isEqualTo(NOW);
        assertThat(accepted.bindingExpiresAt()).isEqualTo(NOW.plusSeconds(604_800));
        clock.now.set(accepted.bindingExpiresAt().minusNanos(1));
        assertThat(intents.accept(scope, key)).isEqualTo(new Outcome.Existing(accepted));
        assertThat(intents.observe(scope, key)).isEqualTo(new Outcome.Existing(accepted));
        clock.now.set(accepted.bindingExpiresAt());
        assertThat(intents.accept(scope, key)).isEqualTo(Outcome.Status.EXPIRY_REQUIRED);
        assertThat(intents.observe(scope, key)).isEqualTo(Outcome.Status.EXPIRY_REQUIRED);
        assertThat(expiryRecordedAt()).isNull();
        assertThat(intents.recordExpiry(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        assertThat(expiryRecordedAt().toInstant()).isEqualTo(accepted.bindingExpiresAt());
        clock.now.set(clock.now.get().plusSeconds(1));
        assertThat(intents.observe(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        assertThat(rowCount()).isOne();
    }

    @Test
    void observedExpiryAndClockRegressionPreserveTheOriginalBinding() {
        var intents = intents();
        var accepted = ((Outcome.Accepted) intents.accept(scope, key)).intent();
        assertThat(intents.recordExpiry(scope, key)).isEqualTo(Outcome.Status.NOT_DUE);
        clock.now.set(accepted.bindingExpiresAt());
        assertThat(intents.observe(scope, key)).isEqualTo(Outcome.Status.EXPIRY_REQUIRED);
        assertThat(intents.recordExpiry(scope, key)).isEqualTo(Outcome.Status.EXPIRED);

        clock.now.set(accepted.bindingExpiresAt().minusSeconds(1));
        var reconstructed = intents();
        assertThat(reconstructed.observe(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        assertThat(reconstructed.accept(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        assertThat(reconstructed.recordExpiry(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        assertThatThrownBy(() -> JdbcClient.create(dataSource).sql("""
                UPDATE customer.registration_intent SET expiry_recorded_at = NULL
                WHERE protected_scope = :scope AND idempotency_key = :key
                """).param("scope", scope.value()).param("key", key.value()).update())
                .isInstanceOf(DataAccessException.class);
        assertThat(expiryRecordedAt().toInstant()).isEqualTo(accepted.bindingExpiresAt());
        assertThat(storedIntent()).isEqualTo(accepted);
        assertThat(rowCount()).isOne();
    }

    @Test
    void concurrentReplayChecksExpiryAfterStatementExecution() throws Exception {
        var intents = intents();
        var accepted = ((Outcome.Accepted) intents.accept(scope, key)).intent();
        clock.now.set(accepted.bindingExpiresAt().minusNanos(1));
        var classifying = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var replay = worker.submit(() -> {
                clock.beforeSecondRead(() -> {
                    classifying.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("Replay expiry check did not resume");
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(interrupted);
                    }
                });
                return intents.accept(scope, key);
            });
            try {
                assertThat(classifying.await(5, TimeUnit.SECONDS)).isTrue();
                clock.now.set(accepted.bindingExpiresAt());
                assertThat(intents.observe(scope, key)).isEqualTo(Outcome.Status.EXPIRY_REQUIRED);
                assertThat(intents.recordExpiry(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
            } finally {
                release.countDown();
            }
            assertThat(replay.get(5, TimeUnit.SECONDS)).isEqualTo(Outcome.Status.EXPIRY_REQUIRED);
            assertThat(intents.observe(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        }
        assertThat(storedIntent()).isEqualTo(accepted);
        assertThat(rowCount()).isOne();
    }

    @Test
    void absentOrDifferentScopeDoesNotDiscloseTheBoundIntent() {
        var intents = intents();
        assertThat(intents.accept(null, key)).isEqualTo(Outcome.Status.DENIED);
        assertThat(intents.observe(null, key)).isEqualTo(Outcome.Status.DENIED);
        assertThat(intents.accept(scope, key)).isInstanceOf(Outcome.Accepted.class);
        var other = new ProtectedScope(UUID.randomUUID());
        assertThat(intents.observe(other, key)).isEqualTo(Outcome.Status.ABSENT);
        assertThat(intents.observe(scope, new IdempotencyKey(UUID.randomUUID()))).isEqualTo(Outcome.Status.ABSENT);
        assertThat(rowCount()).isOne();
    }

    @Test
    void concurrentSubmissionsConvergeOnOneCommittedBinding() throws Exception {
        var intents = intents();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        java.util.concurrent.Callable<Outcome> submit = () -> {
            ready.countDown();
            if (!start.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Concurrent submission did not start");
            }
            return intents.accept(scope, key);
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(submit);
            var second = workers.submit(submit);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var outcomes = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            var accepted = outcomes.stream().filter(Outcome.Accepted.class::isInstance)
                    .map(Outcome.Accepted.class::cast).findFirst().orElseThrow();
            assertThat(outcomes).containsExactlyInAnyOrder(accepted, new Outcome.Existing(accepted.intent()));
            assertThat(intents.observe(scope, key)).isEqualTo(new Outcome.Existing(accepted.intent()));
        }
        assertThat(rowCount()).isOne();
    }

    @Test
    void transactionLocalPresenceIsNotCommittedAndRollbackRemovesIt() {
        var independent = intents();
        var manager = new DataSourceTransactionManager(dataSource) {
            @Override
            protected void prepareForCommit(DefaultTransactionStatus status) {
                assertThat(rowCount()).isOne();
                assertThat(independent.observe(scope, key)).isEqualTo(Outcome.Status.ABSENT);
                throw new DataAccessResourceFailureException("Simulated failure before commit");
            }
        };
        assertThat(intents(manager).accept(scope, key)).isEqualTo(Outcome.Status.UNCERTAIN);
        assertThat(independent.observe(scope, key)).isEqualTo(Outcome.Status.ABSENT);
        assertThat(rowCount()).isZero();
    }

    @Test
    void simulatedLostCommitAcknowledgementReconcilesWithoutCreatingAnotherIntent() {
        var manager = new DataSourceTransactionManager(dataSource) {
            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                super.doCommit(status);
                throw new TransactionSystemException("Simulated lost commit acknowledgement");
            }
        };
        assertThat(intents(manager).accept(scope, key)).isEqualTo(Outcome.Status.UNCERTAIN);
        var intents = intents();
        var recovered = (Outcome.Existing) intents.observe(scope, key);
        assertThat(intents.accept(scope, key)).isEqualTo(recovered);
        assertThat(rowCount()).isOne();
    }

    @Test
    void unreachableStorageDoesNotProduceReliableAbsence() {
        var accepted = ((Outcome.Accepted) intents().accept(scope, key)).intent();
        clock.now.set(accepted.bindingExpiresAt());
        var inaccessible = new DriverManagerDataSource(POSTGRESQL.getJdbcUrl(), "missing_registration_role", "");
        var intents = intents(new DataSourceTransactionManager(inaccessible));
        assertThat(intents.observe(scope, key)).isEqualTo(Outcome.Status.UNAVAILABLE);
        assertThat(intents.accept(scope, key)).isEqualTo(Outcome.Status.UNCERTAIN);
        assertThat(intents.recordExpiry(scope, key)).isEqualTo(Outcome.Status.UNCERTAIN);
    }

    @Test
    void realStatementFailureRollsBackAndPreservesReliableAbsence() {
        assertThat(intents(readOnlyManager()).accept(scope, key)).isEqualTo(Outcome.Status.UNCERTAIN);
        assertThat(intents().observe(scope, key)).isEqualTo(Outcome.Status.ABSENT);
    }

    @Test
    void failedExpiryUpdateLeavesBindingDueAndCanBeReconciled() {
        var intents = intents();
        var accepted = ((Outcome.Accepted) intents.accept(scope, key)).intent();
        clock.now.set(accepted.bindingExpiresAt());

        assertThat(intents(readOnlyManager()).recordExpiry(scope, key)).isEqualTo(Outcome.Status.UNCERTAIN);
        assertThat(expiryRecordedAt()).isNull();
        assertThat(intents.observe(scope, key)).isEqualTo(Outcome.Status.EXPIRY_REQUIRED);
        assertThat(intents.recordExpiry(new ProtectedScope(UUID.randomUUID()), key)).isEqualTo(Outcome.Status.ABSENT);
        assertThat(expiryRecordedAt()).isNull();
        assertThat(intents.recordExpiry(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        assertThat(intents().observe(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        assertThat(storedIntent()).isEqualTo(accepted);
        assertThat(rowCount()).isOne();
    }

    @Test
    void controlledCallerKeepsExpiryUnresolvedAfterReconstructionReturnsExisting() {
        var original = intents();
        var accepted = ((Outcome.Accepted) original.accept(scope, key)).intent();
        clock.now.set(accepted.bindingExpiresAt());
        assertThat(original.observe(scope, key)).isEqualTo(Outcome.Status.EXPIRY_REQUIRED);

        // The caller retains this obligation when it reconstructs the intent capability.
        Outcome recording = intents(readOnlyManager()).recordExpiry(scope, key);
        assertThat(recording).isEqualTo(Outcome.Status.UNCERTAIN);
        clock.now.set(accepted.bindingExpiresAt().minusSeconds(1));
        var reconstructed = intents();
        Outcome observation = reconstructed.observe(scope, key);
        assertThat(observation).isEqualTo(new Outcome.Existing(accepted));
        assertThat(expiryRecordedAt()).isNull();
        assertThat(reconcileUncertainExpiry(observation)).isEqualTo(Outcome.Status.UNCERTAIN);

        clock.now.set(accepted.bindingExpiresAt());
        assertThat(reconstructed.recordExpiry(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        assertThat(reconcileUncertainExpiry(reconstructed.observe(scope, key))).isEqualTo(Outcome.Status.EXPIRED);
        assertThat(storedIntent()).isEqualTo(accepted);
        assertThat(rowCount()).isOne();
    }

    // Example controlled caller policy for an unresolved expiry, never a resumption decision.
    private static Outcome.Status reconcileUncertainExpiry(Outcome observation) {
        return observation == Outcome.Status.EXPIRED ? Outcome.Status.EXPIRED : Outcome.Status.UNCERTAIN;
    }

    private DataSourceTransactionManager readOnlyManager() {
        return new DataSourceTransactionManager(dataSource) {
            @Override
            protected void prepareTransactionalConnection(java.sql.Connection connection,
                                                           org.springframework.transaction.TransactionDefinition definition)
                    throws java.sql.SQLException {
                super.prepareTransactionalConnection(connection, definition);
                try (var statement = connection.createStatement()) {
                    statement.execute("SET TRANSACTION READ ONLY");
                }
            }
        };
    }

    @Test
    void cleanMigrationAndDatabaseDeadlineConstraintAreEffective() {
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("29.1");
        assertThatThrownBy(() -> JdbcClient.create(dataSource).sql("""
                INSERT INTO customer.registration_intent
                    (intent_id, protected_scope, idempotency_key, accepted_at, binding_expires_at) VALUES
                    (:intent, :scope, :key, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """).param("intent", UUID.randomUUID()).param("scope", scope.value())
                .param("key", key.value()).update()).isInstanceOf(DataAccessException.class);
        assertThat(intents().observe(scope, key)).isEqualTo(Outcome.Status.ABSENT);
    }

    @Test
    void upgradesV18WithoutChangingExistingCustomerRelationships() {
        JdbcClient.create(dataSource).sql("CREATE DATABASE registration_intent_v18_test").update();
        var source = new DriverManagerDataSource(
                POSTGRESQL.getJdbcUrl().replace("/" + POSTGRESQL.getDatabaseName(), "/registration_intent_v18_test"),
                POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
        Flyway.configure().dataSource(source).target("18").load().migrate();
        var jdbc = JdbcClient.create(source);
        jdbc.sql("INSERT INTO customer.account_relationship VALUES (:customer, :account)")
                .param("customer", UUID.randomUUID()).param("account", UUID.randomUUID()).update();
        var upgrade = Flyway.configure().dataSource(source).load();
        assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(12); // V19–V29.1
        upgrade.validate();
        assertThat(jdbc.sql("SELECT count(*) FROM customer.account_relationship").query(Long.class).single()).isOne();
        assertThat(intents(new DataSourceTransactionManager(source)).accept(scope, key)).isInstanceOf(Outcome.Accepted.class);
    }

    @Test
    void concurrentExpiryCommandsConvergeOnTheSameCommittedMarker() throws Exception {
        var accepted = ((Outcome.Accepted) intents().accept(scope, key)).intent();
        clock.now.set(accepted.bindingExpiresAt());
        var readUnmarked = new CountDownLatch(2);
        java.util.concurrent.Callable<Outcome> expire = () -> {
            clock.beforeNextRead(() -> {
                readUnmarked.countDown();
                try {
                    if (!readUnmarked.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("Concurrent expiry did not reach the write boundary");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
            });
            return intents().recordExpiry(scope, key);
        };
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(expire);
            var second = workers.submit(expire);
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(Outcome.Status.EXPIRED);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(Outcome.Status.EXPIRED);
        }
        assertThat(expiryRecordedAt().toInstant()).isEqualTo(accepted.bindingExpiresAt());
        assertThat(storedIntent()).isEqualTo(accepted);
        assertThat(rowCount()).isOne();
    }

    @Test
    void simulatedLostExpiryAcknowledgementReconcilesAgainstDurableExpiry() {
        var intents = intents();
        var accepted = ((Outcome.Accepted) intents.accept(scope, key)).intent();
        clock.now.set(accepted.bindingExpiresAt());
        var manager = new DataSourceTransactionManager(dataSource) {
            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                super.doCommit(status);
                throw new TransactionSystemException("Simulated lost expiry acknowledgement");
            }
        };
        assertThat(intents(manager).recordExpiry(scope, key)).isEqualTo(Outcome.Status.UNCERTAIN);
        clock.now.set(NOW);
        assertThat(intents().observe(scope, key)).isEqualTo(Outcome.Status.EXPIRED);
        assertThat(storedIntent()).isEqualTo(accepted);
        assertThat(rowCount()).isOne();
    }

    private java.time.OffsetDateTime expiryRecordedAt() {
        return JdbcClient.create(dataSource).sql("""
                SELECT expiry_recorded_at FROM customer.registration_intent
                WHERE protected_scope = :scope AND idempotency_key = :key
                """).param("scope", scope.value()).param("key", key.value())
                .query(java.time.OffsetDateTime.class).optional().orElse(null);
    }

    private RegistrationIntent storedIntent() {
        return JdbcClient.create(dataSource).sql("""
                SELECT intent_id, accepted_at, binding_expires_at FROM customer.registration_intent
                WHERE protected_scope = :scope AND idempotency_key = :key
                """).param("scope", scope.value()).param("key", key.value())
                .query((row, ignored) -> new RegistrationIntent(
                        new RegistrationIntent.Id(row.getObject("intent_id", UUID.class)),
                        row.getObject("accepted_at", java.time.OffsetDateTime.class).toInstant(),
                        row.getObject("binding_expires_at", java.time.OffsetDateTime.class).toInstant()))
                .single();
    }

    private long rowCount() {
        return JdbcClient.create(dataSource).sql("""
                SELECT count(*) FROM customer.registration_intent
                WHERE protected_scope = :scope AND idempotency_key = :key
                """).param("scope", scope.value()).param("key", key.value()).query(Long.class).single();
    }

    private DurableRegistrationIntents intents() {
        return intents(new DataSourceTransactionManager(dataSource));
    }

    private DurableRegistrationIntents intents(DataSourceTransactionManager manager) {
        return new DurableRegistrationIntents(new JdbcRegistrationIntentAdapter(manager, clock));
    }

    private static final class TestClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
        private final ThreadLocal<Runnable> nextRead = new ThreadLocal<>();

        void beforeNextRead(Runnable action) {
            nextRead.set(action);
        }

        void beforeSecondRead(Runnable action) {
            beforeNextRead(() -> beforeNextRead(action));
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now.get(), zone); }
        @Override public Instant instant() {
            Runnable action = nextRead.get();
            if (action != null) {
                nextRead.remove();
                action.run();
            }
            return now.get();
        }
    }
}
