package com.enterprise.fashion.ecommerce.category.adapter.out.persistence;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import com.enterprise.fashion.ecommerce.category.qualification.CategoryJdbcObservation;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@Testcontainers
@Tag("integration")
class CategorySqlDeadlineIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18");
    private static DriverManagerDataSource source;
    private static DataSourceTransactionManager manager;
    private static TransactionTemplate tx;
    private static JdbcClient db;

    @BeforeAll
    static void migrate() {
        source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(source).load().migrate();
        manager = new DataSourceTransactionManager(source);
        tx = new TransactionTemplate(manager);
        db = JdbcClient.create(source);
    }

    @ParameterizedTest
    @ValueSource(longs = {100_000_000L, 99_500_000L, 75_000_000L, 20_000_000L})
    void actualSettingsQueryMustLeaveSafeAllowanceBeforeProtectedSql(long settingsCostNanos) {
        var clock = new AtomicLong();
        var proxy = observeSettings(() -> clock.addAndGet(settingsCostNanos));
        var executions = new AtomicInteger();
        var statements = new CategoryJdbcObservation(source, sql -> sql, (sql, method) -> {
            if (method.getName().startsWith("execute")) executions.incrementAndGet();
        });
        var store = new PostgresCategoryLifecycleStore(proxy, statements, clock::get);
        var id = UUID.randomUUID();
        if (settingsCostNanos > TimeUnit.MILLISECONDS.toNanos(50)) {
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> store.find(id, 100_000_000)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(executions).hasValue(0);
        } else {
            tx.executeWithoutResult(status -> {
                db.sql("SET LOCAL statement_timeout = '30ms'").update();
                db.sql("SET LOCAL lock_timeout = '7ms'").update();
                db.sql("SET LOCAL transaction_timeout = '80ms'").update();
                assertThat(store.find(id, 100_000_000)).isNull();
                assertThat(db.sql("SHOW statement_timeout").query(String.class).single()).isEqualTo("30ms");
                assertThat(db.sql("SHOW lock_timeout").query(String.class).single()).isEqualTo("7ms");
                assertThat(db.sql("SHOW transaction_timeout").query(String.class).single()).isEqualTo("80ms");
            });
            assertThat(executions).hasValue(1);
        }
    }
    @Test
    void batchTimeoutQuarantinesPermitsWhenRealSettingsTransactionCleanupIsUnknown() throws Exception {
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var proxy = observeSettings(() -> {
            entered.countDown();
            boolean interrupted = false;
            while (release.getCount() > 0) {
                try {
                    release.await();
                } catch (InterruptedException cancellation) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        });
        var request = new BatchRequest("fixture", "CONTROLLED", Action.OBSERVE_BATCH, "FIXTURE_REVIEW",
                UUID.randomUUID(), List.of("exact-product"));
        var authority = new Authority() {
            @Override public Scope authorize(Scope scope) { return null; }
            @Override public BatchRequest authorizeBatch(BatchRequest scope) { return request; }
        };
        var executions = new AtomicInteger();
        var statements = new CategoryJdbcObservation(source, sql -> sql, (sql, method) -> {
            if (method.getName().startsWith("execute")) executions.incrementAndGet();
        });
        var store = new PostgresCategoryLifecycleStore(proxy, statements);
        var completed = new CountDownLatch(2);
        var outcomes = new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
        var observedReads = new TransactionTemplate(manager) {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> callback) {
                return super.execute(status -> {
                    org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                            new org.springframework.transaction.support.TransactionSynchronization() {
                                @Override public void afterCompletion(int state) {
                                    outcomes.add(state);
                                    completed.countDown();
                                }
                            });
                    return callback.doInTransaction(status);
                });
            }
        };
        var service = new CategoryLifecycleOperations(authority, (id, deadline) -> {
            throw new AssertionError("Category classification evidence does not read Product storage");
        }, store, observedReads, tx);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> service.observeBatch(request));
            var second = executor.submit(() -> service.observeBatch(request));
            try {
                assertThat(entered.await(3, TimeUnit.SECONDS)).isTrue();
                assertThat(first.get(3, TimeUnit.SECONDS)).isEqualTo(Code.UNAVAILABLE);
                assertThat(second.get(3, TimeUnit.SECONDS)).isEqualTo(Code.UNAVAILABLE);
                assertThat(service.observeBatch(request)).isEqualTo(Code.UNAVAILABLE);
                verify(proxy, times(2)).sql(contains("set_config"));
                assertThat(executions).hasValue(0);
            } finally {
                release.countDown();
            }
        }
        assertThat(completed.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(outcomes).containsExactly(
                org.springframework.transaction.support.TransactionSynchronization.STATUS_UNKNOWN,
                org.springframework.transaction.support.TransactionSynchronization.STATUS_UNKNOWN);
        assertThat(service.observeBatch(request)).isEqualTo(Code.UNAVAILABLE);
        verify(proxy, times(2)).sql(contains("set_config"));
        assertThat(executions).hasValue(0);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "INSERT,100000000, false", "SELECT,100000000,false", "SELECT,20000000,true",
            "SELECT,99500000,false", "SELECT,75000000,false"
    })
    void guardedExecutionRechecksAfterActualDriverParameterBinding(String operation, long bindCostNanos,
                                                                  boolean executes) {
        var clock = new AtomicLong();
        var bindings = new AtomicInteger();
        var executions = new AtomicInteger();
        var statements = new CategoryJdbcObservation(source, sql -> sql, (sql, method) -> {
            if (method.getName().startsWith("set") && bindings.getAndIncrement() == 0) {
                clock.addAndGet(bindCostNanos);
            }
            if (method.getName().startsWith("execute")) executions.incrementAndGet();
        });
        var store = new PostgresCategoryLifecycleStore(db, statements, clock::get);
        UUID id = UUID.randomUUID();
        Runnable work = () -> tx.executeWithoutResult(status -> {
            if (operation.equals("INSERT")) {
                var scope = new Scope("fixture", "CONTROLLED", Action.ENABLE, null, null,
                        UUID.randomUUID(), id, 0, null);
                store.append(scope, new Receipt(id, Code.ENABLED, 1), null, 100_000_000);
            } else {
                assertThat(store.find(id, 100_000_000)).isNull();
            }
        });
        if (executes) {
            work.run();
        } else {
            assertThatThrownBy(work::run).isInstanceOf(IllegalStateException.class);
        }
        assertThat(bindings.get()).isPositive();
        assertThat(executions).hasValue(executes ? 1 : 0);
    }

    @SuppressWarnings("unchecked")
    private static JdbcClient observeSettings(Runnable afterDatabaseExecution) {
        var proxy = mock(JdbcClient.class, delegatesTo(db));
        doAnswer(call -> {
            String sql = call.getArgument(0);
            var settings = db.sql(sql);
            if (!sql.contains("set_config")) return settings;
            var observed = mock(JdbcClient.StatementSpec.class, delegatesTo(settings));
            doAnswer(statement -> {
                settings.param(statement.getArgument(0, String.class), statement.getArgument(1));
                return observed;
            }).when(observed).param(anyString(), any());
            doAnswer(query -> {
                RowMapper<Object> mapper = query.getArgument(0);
                return settings.query((row, index) -> {
                    afterDatabaseExecution.run();
                    return mapper.mapRow(row, index);
                });
            }).when(observed).query(any(RowMapper.class));
            return observed;
        }).when(proxy).sql(anyString());
        return proxy;
    }

}
