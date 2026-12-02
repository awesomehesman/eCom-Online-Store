package com.enterprise.fashion.ecommerce.inventory.adapter.out.persistence;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Action;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Grant;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Intent;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPolicyPort;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPolicyPort.Policy;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPolicyPort.Scope;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.*;
import com.enterprise.fashion.ecommerce.inventory.application.query.ObserveInventoryProductAssociation;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.InitializeStock;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.ManageStockReservations;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.ManageStockReservations.Availability;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.ManageStockReservations.Mutation;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import com.enterprise.fashion.ecommerce.product.application.usecase.CreateDraftProduct;
import com.enterprise.fashion.ecommerce.product.domain.model.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@Testcontainers
class ControlledReservationIntegrationTest {
    @Container @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Duration HOLD = Duration.ofMinutes(3);
    private static final String LOCATION = "controlled-location";

    @Autowired CreateDraftProduct products;
    @Autowired ObserveInventoryProductAssociation associations;
    @Autowired JdbcClient jdbc;
    @Autowired JdbcTemplate sql;
    @Autowired PlatformTransactionManager manager;
    @Autowired ApplicationContext application;

    private final UUID actor = UUID.randomUUID();
    private final AtomicReference<Instant> time = new AtomicReference<>(START);
    private final Locations locations = reference -> new LocationEvidence(reference,
            LOCATION.equals(reference) ? LocationStatus.ELIGIBLE : LocationStatus.UNKNOWN, "location");
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return time.get(); }
    };

    @Test
    void exactAllocationReleaseAndExpiryPreserveZeroAndTerminalHistory() {
        Resource resource = stock();
        var service = service();
        assertThat(service.available(resource).quantity()).isEqualTo(20L);
        Intent five = reserve(resource, 5);
        Intent fifteen = reserve(resource, 15);
        assertThat(service.execute(five)).isEqualTo(Mutation.COMMITTED);
        assertThat(service.available(resource).quantity()).isEqualTo(15L);
        assertThat(service.execute(fifteen)).isEqualTo(Mutation.COMMITTED);
        assertThat(service.available(resource).status()).isEqualTo(Availability.ZERO);
        assertThat(service.available(resource).quantity()).isZero();
        assertThat(service.execute(reserve(resource, 1))).isEqualTo(Mutation.INSUFFICIENT);
        assertThat(service.execute(five)).isEqualTo(Mutation.REPLAYED);
        assertThat(service.execute(new Intent(five.operation(), five.action(), five.reservation(),
                resource, five.checkout(), 4, five.correlation()))).isEqualTo(Mutation.CONFLICT);
        var release = release(five);
        assertThat(service.execute(release)).isEqualTo(Mutation.COMMITTED);
        assertThat(service.execute(release)).isEqualTo(Mutation.REPLAYED);
        assertThat(service.execute(release(five))).isEqualTo(Mutation.RELEASED);
        assertThat(service.available(resource).quantity()).isEqualTo(5L);
        time.set(START.plus(HOLD));
        assertThat(service.available(resource).quantity()).isEqualTo(20L);
        assertThat(watermark(resource)).isEqualTo(START.plus(HOLD));
        var reconstructed = service();
        assertThat(reconstructed.execute(release(fifteen))).isEqualTo(Mutation.EXPIRED);
        assertThat(reconstructed.execute(fifteen)).isEqualTo(Mutation.REPLAYED);
        assertThat(reconstructed.reconcile(fifteen)).isEqualTo(Mutation.COMMITTED);
        time.set(START);
        assertThat(reconstructed.available(resource).status()).isEqualTo(Availability.UNAVAILABLE);
        assertThat(reconstructed.available(resource).quantity()).isNull();
        time.set(START.plus(HOLD).plusSeconds(1));
        assertThat(reconstructed.available(resource).quantity()).isEqualTo(20L);
    }

    @Test
    void rolledBackAvailabilityOnlyExpiryDoesNotEstablishDurableExpiry() {
        var resource = stock();
        assertThat(service().execute(reserve(resource, 5))).isEqualTo(Mutation.COMMITTED);
        time.set(START.plus(HOLD));
        var rollback = new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> callback) {
                return new TransactionTemplate(manager).execute(status -> {
                    assertThat(callback.doInTransaction(status))
                            .isEqualTo(new ManageStockReservations.AvailableStock(Availability.POSITIVE, 20L));
                    throw new TransactionSystemException("Force rollback after evaluating expiry");
                });
            }
        };
        assertThat(service(rollback).available(resource).status()).isEqualTo(Availability.UNAVAILABLE);
        assertThat(watermark(resource)).isEqualTo(START);
        var reconstructed = service();
        time.set(START);
        assertThat(reconstructed.available(resource).quantity()).isEqualTo(15L);
    }

    @Test
    void committedAvailabilityOnlyExpirySurvivesLostAcknowledgementAndClockRegression() {
        var resource = stock();
        var intent = reserve(resource, 5);
        assertThat(service().execute(intent)).isEqualTo(Mutation.COMMITTED);
        time.set(START.plus(HOLD));
        var uncertain = service(loseCommitAcknowledgement()).available(resource);
        assertThat(uncertain.status()).isEqualTo(Availability.UNAVAILABLE);
        assertThat(uncertain.quantity()).isNull();
        assertThat(watermark(resource)).isEqualTo(START.plus(HOLD));
        var reconstructed = service();
        time.set(START.plus(HOLD).minusSeconds(1));
        var regressed = reconstructed.available(resource);
        assertThat(regressed.status()).isEqualTo(Availability.UNAVAILABLE);
        assertThat(regressed.quantity()).isNull();
        assertThat(reconstructed.execute(release(intent))).isEqualTo(Mutation.UNAVAILABLE);
        time.set(START.plus(HOLD));
        assertThat(reconstructed.execute(release(intent))).isEqualTo(Mutation.EXPIRED);
        assertThat(reconstructed.available(resource).quantity()).isEqualTo(20L);
    }

    @Test
    void auditFailureRollsBackAndLostCommitAcknowledgementReconciles() {
        var resource = stock();
        var intent = reserve(resource, 7);
        sql.execute("ALTER TABLE inventory.reservation_operation ADD CONSTRAINT reject_audit CHECK (decision_reference <> 'decision') NOT VALID");
        try {
            assertThat(service().execute(intent)).isEqualTo(Mutation.UNRESOLVED);
            assertThat(service().reconcile(intent)).isEqualTo(Mutation.ABSENT);
            assertThat(service().available(resource).quantity()).isEqualTo(20L);
        } finally {
            sql.execute("ALTER TABLE inventory.reservation_operation DROP CONSTRAINT reject_audit");
        }
        var lost = loseCommitAcknowledgement();
        assertThat(service(lost).execute(intent)).isEqualTo(Mutation.UNRESOLVED);
        assertThat(service().reconcile(intent)).isEqualTo(Mutation.COMMITTED);
        assertThat(service().available(resource).quantity()).isEqualTo(13L);
        var release = release(intent);
        assertThat(service(lost).execute(release)).isEqualTo(Mutation.UNRESOLVED);
        assertThat(service().reconcile(release)).isEqualTo(Mutation.COMMITTED);
        assertThat(service().available(resource).quantity()).isEqualTo(20L);
        assertThatThrownBy(() -> sql.update("UPDATE inventory.reservation_operation SET quantity = 0 WHERE operation_id = ?",
                intent.operation())).hasMessageContaining("immutable");
    }

    @Test
    void competingReservationsBlockOnStockAndCannotOversell() throws Exception {
        var resource = stock();
        var independent = stock();
        var first = reserve(resource, 15);
        var second = reserve(resource, 10);
        var locked = new CompletableFuture<Integer>();
        var waiting = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var winner = service(instrument(() -> {}, () -> {
            locked.complete(pid());
            try {
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }));
        var contender = service(instrument(() -> waiting.complete(pid()), () -> {}));
        try (var workers = Executors.newFixedThreadPool(2)) {
            var one = workers.submit(() -> winner.execute(first));
            try {
                int blocker = locked.get(10, TimeUnit.SECONDS);
                var two = workers.submit(() -> contender.execute(second));
                assertBlocked(waiting.get(10, TimeUnit.SECONDS), blocker);
                assertThat(service().execute(reserve(independent, 20))).isEqualTo(Mutation.COMMITTED);
                release.countDown();
                assertThat(one.get(10, TimeUnit.SECONDS)).isEqualTo(Mutation.COMMITTED);
                assertThat(two.get(10, TimeUnit.SECONDS)).isEqualTo(Mutation.INSUFFICIENT);
            } finally {
                release.countDown();
            }
        }
        assertThat(service().available(resource).quantity()).isEqualTo(5L);
    }

    @Test
    void normalStartupHasNoReservationCompositionAndUnknownScopeSuppliesNoQuantity() {
        assertThat(application.getBeansOfType(ManageStockReservations.class)).isEmpty();
        assertThat(application.getBeansOfType(ReservationAuthority.class)).isEmpty();
        assertThat(application.getBeansOfType(ReservationPolicyPort.class)).isEmpty();
        var resource = stock();
        var unknown = compose(new TransactionTemplate(manager), r -> new Policy("unknown", LOCATION, Scope.UNKNOWN, HOLD));
        assertThat(unknown.available(resource).status()).isEqualTo(Availability.UNKNOWN_OBLIGATIONS);
        assertThat(unknown.available(resource).quantity()).isNull();
        assertThat(unknown.execute(reserve(resource, 1))).isEqualTo(Mutation.UNAVAILABLE);
    }

    @Test
    void releaseAndReservationShareStockOrderingAndDirectInvalidWriteFails() throws Exception {
        var resource = stock();
        var held = reserve(resource, 20);
        assertThat(service().execute(held)).isEqualTo(Mutation.COMMITTED);
        var locked = new CompletableFuture<Integer>();
        var waiting = new CompletableFuture<Integer>();
        var finish = new CountDownLatch(1);
        var releaser = service(instrument(() -> {}, () -> {
            locked.complete(pid());
            try {
                assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }));
        var contender = service(instrument(() -> waiting.complete(pid()), () -> {}));
        try (var workers = Executors.newFixedThreadPool(2)) {
            var release = workers.submit(() -> releaser.execute(release(held)));
            try {
                int blocker = locked.get(10, TimeUnit.SECONDS);
                var replacement = workers.submit(() -> contender.execute(reserve(resource, 20)));
                assertBlocked(waiting.get(10, TimeUnit.SECONDS), blocker);
                finish.countDown();
                assertThat(release.get(10, TimeUnit.SECONDS)).isEqualTo(Mutation.COMMITTED);
                assertThat(replacement.get(10, TimeUnit.SECONDS)).isEqualTo(Mutation.COMMITTED);
            } finally {
                finish.countDown();
            }
        }
        assertThat(service().available(resource).status()).isEqualTo(Availability.ZERO);
        assertThatThrownBy(() -> sql.update("""
                INSERT INTO inventory.reservation_operation (
                    operation_id, action, reservation_id, product_reference, variant_reference, location_reference,
                    checkout_reference, quantity, recorded_at, expires_at, correlation, actor, assignment_reference,
                    assurance_reference, decision_reference, policy_reference, product_revision, location_evidence)
                SELECT ?, 'RESERVE', ?, product_reference, variant_reference, location_reference,
                       checkout_reference, 0, recorded_at, expires_at, correlation, actor, assignment_reference,
                       assurance_reference, decision_reference, policy_reference, product_revision, location_evidence
                FROM inventory.reservation_operation WHERE operation_id = ?
                """, UUID.randomUUID(), UUID.randomUUID(), held.operation())).hasMessageContaining("check constraint");
    }

    @Test
    void v23RejectsDirectLifecycleAndAllocationViolations() {
        var resource = stock();
        var held = reserve(resource, 10);
        assertThat(service().execute(held)).isEqualTo(Mutation.COMMITTED);
        String variant = resource.association().variantReference();
        assertThatThrownBy(() -> sql.update("""
                UPDATE inventory.reservation_time SET observed_at = observed_at - INTERVAL '1 second'
                WHERE variant_reference = ?
                """, variant)).hasMessageContaining("cannot regress or be removed");
        assertThatThrownBy(() -> sql.update("DELETE FROM inventory.reservation_time WHERE variant_reference = ?", variant))
                .hasMessageContaining("cannot regress or be removed");
        assertThatThrownBy(() -> sql.execute("TRUNCATE inventory.reservation_time"))
                .hasMessageContaining("cannot regress or be removed");
        assertThat(watermark(resource)).isEqualTo(START);

        assertThatThrownBy(() -> insertFrom(held, Action.RESERVE, UUID.randomUUID(), held.checkout(), 11))
                .hasMessageContaining("Reservation exceeds on-hand Stock");
        assertThatThrownBy(() -> insertFrom(held, Action.RESERVE, held.reservation(), held.checkout(), 10))
                .hasMessageContaining("reservation_one_creation");
        assertThatThrownBy(() -> insertFrom(held, Action.RELEASE, held.reservation(), "other-checkout", 10))
                .hasMessageContaining("foreign key constraint");
        assertThat(service().available(resource).quantity()).isEqualTo(10L);

        assertThat(service().execute(release(held))).isEqualTo(Mutation.COMMITTED);
        assertThatThrownBy(() -> insertFrom(held, Action.RELEASE, held.reservation(), held.checkout(), 10))
                .hasMessageContaining("reservation_one_release");
        assertThatThrownBy(() -> sql.update(
                "DELETE FROM inventory.reservation_operation WHERE operation_id = ?", held.operation()))
                .hasMessageContaining("immutable");
        assertThatThrownBy(() -> sql.execute("TRUNCATE inventory.reservation_operation"))
                .hasMessageContaining("immutable");
        assertThat(service().reconcile(held)).isEqualTo(Mutation.COMMITTED);
        assertThat(service().available(resource).quantity()).isEqualTo(20L);
    }

    private void insertFrom(Intent source, Action action, UUID reservation, String checkout, long quantity) {
        sql.update("""
                INSERT INTO inventory.reservation_operation (
                    operation_id, action, reservation_id, product_reference, variant_reference, location_reference,
                    checkout_reference, quantity, recorded_at, expires_at, creation_operation, correlation, actor,
                    assignment_reference, assurance_reference, decision_reference, policy_reference, product_revision,
                    location_evidence)
                SELECT ?, ?, ?, product_reference, variant_reference, location_reference,
                       ?, ?, recorded_at, expires_at, ?, correlation, actor,
                       assignment_reference, assurance_reference, decision_reference, policy_reference, product_revision,
                       location_evidence
                FROM inventory.reservation_operation WHERE operation_id = ?
                """, UUID.randomUUID(), action.name(), reservation, checkout, quantity,
                action == Action.RELEASE ? source.operation() : null, source.operation());
    }

    @Test
    void v23UpgradesExistingV22StockWithoutCreatingAnyReservation() {
        sql.execute("CREATE DATABASE reservation_v22_upgrade");
        var source = new DriverManagerDataSource(POSTGRESQL.getJdbcUrl().replace(
                "/" + POSTGRESQL.getDatabaseName(), "/reservation_v22_upgrade"),
                POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
        Flyway.configure().dataSource(source).target("22").load().migrate();
        var prior = new JdbcTemplate(source);
        prior.update("""
                INSERT INTO inventory.stock_initialization (variant_reference, location_reference,
                   product_reference, quantity, operation_id, correlation, product_lifecycle,
                   product_revision, location_evidence, actor, assignment_reference, assurance_reference,
                   decision_reference, independent_approval_required)
                VALUES ('upgrade-variant', 'upgrade-location', 'upgrade-product', 20, ?, 'upgrade',
                   'DRAFT', 'revision', 'location', ?, 'assignment', 'assurance', 'decision', false)
                """, UUID.randomUUID(), actor);
        var upgrade = Flyway.configure().dataSource(source).target("23").load();
        assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(1);
        upgrade.validate();
        assertThat(prior.queryForObject("SELECT quantity FROM inventory.stock_initialization", Long.class)).isEqualTo(20L);
        assertThat(prior.queryForObject("SELECT count(*) FROM inventory.reservation_operation", Integer.class)).isZero();
    }

    private TransactionOperations loseCommitAcknowledgement() {
        return new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> callback) {
                new TransactionTemplate(manager).execute(callback);
                throw new TransactionSystemException("Synthetic lost acknowledgement");
            }
        };
    }

    private Instant watermark(Resource resource) {
        return sql.queryForObject("""
                SELECT observed_at FROM inventory.reservation_time
                WHERE variant_reference = ? AND location_reference = ?
                """, (row, index) -> row.getObject(1, OffsetDateTime.class).toInstant(),
                resource.association().variantReference(), resource.location());
    }

    private int pid() { return sql.queryForObject("SELECT pg_backend_pid()", Integer.class); }

    private void assertBlocked(int waiting, int blocking) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (Boolean.TRUE.equals(sql.queryForObject("SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class,
                    blocking, waiting))) return;
        }
        throw new AssertionError("Reservation contender did not block on the Stock row");
    }

    private TransactionOperations instrument(Runnable before, Runnable after) {
        return new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> callback) {
                return new TransactionTemplate(manager).execute(status -> {
                    before.run();
                    T result = callback.doInTransaction(status);
                    after.run();
                    return result;
                });
            }
        };
    }

    private ManageStockReservations service() { return service(new TransactionTemplate(manager)); }
    private ManageStockReservations service(TransactionOperations transactions) {
        return compose(transactions, r -> new Policy("controlled-policy", LOCATION, Scope.FIXED_STOCK_RESERVATIONS_ONLY, HOLD));
    }

    private ManageStockReservations compose(TransactionOperations transactions, ReservationPolicyPort policy) {
        return new ManageStockReservations(associations, locations, policy,
                context -> new Grant(context, actor, Currentness.CURRENT, "assignment", "assurance",
                        "decision", ApprovalRequirement.NOT_REQUIRED, null),
                new PostgresReservationPersistenceAdapter(jdbc), clock, transactions);
    }

    private Resource stock() {
        var product = new ProductId("p-" + UUID.randomUUID());
        var variant = new ProductVariantId("v-" + UUID.randomUUID());
        var family = ProductFamily.APPAREL;
        var standard = ProductAttributeStandard.INITIAL;
        products.create(new CreateDraftProduct.Command(product, family, standard, false, true,
                List.of(new ProductVariant(variant, product, new VariantConfiguration(family, standard,
                        false, true, null, new ProductColour("BLACK")), null, null)),
                new ProductContent("Coat", "Winter"), List.of()));
        var resource = new Resource(new InventoryResourceReference(product.value(), variant.value()), LOCATION);
        var tx = new TransactionTemplate(manager);
        var initializer = new InitializeStock(associations, locations,
                ctx -> new Authorized(ctx, actor, Currentness.CURRENT, "assignment", "assurance", "stock-decision",
                        ApprovalRequirement.NOT_REQUIRED, null), new PostgresStockPersistenceAdapter(jdbc), tx, tx);
        assertThat(initializer.initialize(new com.enterprise.fashion.ecommerce.inventory.application.port.out
                .StockInitializationAuthority.Intent(UUID.randomUUID(), new Stock(resource, 20), "stock")))
                .isEqualTo(InitializeStock.Outcome.COMMITTED);
        return resource;
    }

    private static Intent reserve(Resource resource, long quantity) {
        return new Intent(UUID.randomUUID(), Action.RESERVE, UUID.randomUUID(), resource,
                "checkout-" + UUID.randomUUID(), quantity, "reserve");
    }

    private static Intent release(Intent original) {
        return new Intent(UUID.randomUUID(), Action.RELEASE, original.reservation(), original.resource(),
                original.checkout(), original.quantity(), "release");
    }
}
