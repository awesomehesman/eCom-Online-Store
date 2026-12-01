package com.enterprise.fashion.ecommerce.inventory.adapter.out.persistence;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.*;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.application.query.ObserveInventoryProductAssociation;
import com.enterprise.fashion.ecommerce.inventory.application.query.ObserveStock;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.InitializeStock;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.product.application.usecase.CreateDraftProduct;
import com.enterprise.fashion.ecommerce.product.domain.model.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static com.enterprise.fashion.ecommerce.inventory.application.usecase.InitializeStock.Outcome.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@Testcontainers
class ControlledStockInitializationIntegrationTest {
    @Container @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    @Autowired CreateDraftProduct products;
    @Autowired ObserveInventoryProductAssociation associations;
    @Autowired JdbcClient jdbc;
    @Autowired JdbcTemplate sql;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ApplicationContext application;

    private static final String LOCATION = "isolated-location";
    private final UUID actor = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();
    private final Locations locations = location -> new LocationEvidence(location,
            LOCATION.equals(location) ? LocationStatus.ELIGIBLE : LocationStatus.UNKNOWN, "location-evidence");

    @ParameterizedTest
    @ValueSource(longs = {0, 7, Long.MAX_VALUE})
    void persistsExplicitQuantityWithRealProductEvidenceAndImmutableAudit(long quantity) {
        var resource = fixture();
        var intent = intent(resource, quantity, "quantity");
        var initializer = initializer(new TransactionTemplate(transactions));
        assertThat(observer().observe(resource).status()).isEqualTo(ObserveStock.Status.ABSENT);
        assertThat(initializer.initialize(intent)).isEqualTo(COMMITTED);
        assertThat(observer().observe(resource).stock()).isEqualTo(intent.stock());
        assertThat(initializer.initialize(intent)).isEqualTo(REPLAYED);
        assertThat(initializer.initialize(intent(resource, 2, "other"))).isEqualTo(CONFLICT);
        var changed = new Intent(intent.operation(), new Stock(resource, 3), intent.correlation());
        assertThat(initializer.initialize(changed)).isEqualTo(CONFLICT);
        assertThat(initializer.reconcile(changed)).isEqualTo(CONFLICT);
        assertThat(initializer.reconcile(intent)).isEqualTo(COMMITTED);
        assertThat(sql.queryForMap("""
                SELECT actor, approver, location_evidence, decision_reference, product_lifecycle
                  FROM inventory.stock_initialization WHERE operation_id = ?
                """, intent.operation())).containsEntry("actor", actor).containsEntry("approver", approver)
                .containsEntry("location_evidence", "location-evidence").containsEntry("decision_reference", "decision")
                .containsEntry("product_lifecycle", "DRAFT");
        assertThatThrownBy(() -> sql.update("UPDATE inventory.stock_initialization SET quantity = 1 WHERE operation_id = ?",
                intent.operation())).hasMessageContaining("immutable");
        assertThatThrownBy(() -> sql.update("DELETE FROM inventory.stock_initialization WHERE operation_id = ?",
                intent.operation())).hasMessageContaining("immutable");
    }

    @Test
    void rejectsWrongAssociationAndUnknownLocationWithoutCreatingStock() {
        var resource = fixture();
        var initializer = initializer(new TransactionTemplate(transactions));
        var wrong = new Stock.Resource(new InventoryResourceReference(resource.association().productReference(),
                "other-variant"), LOCATION);
        assertThat(initializer.initialize(intent(wrong, 0, "wrong"))).isEqualTo(DENIED);
        assertThat(observer().observe(wrong).status()).isEqualTo(ObserveStock.Status.VARIANT_NOT_ASSOCIATED);
        var unknown = new Stock.Resource(resource.association(), "unknown");
        assertThat(initializer.initialize(intent(unknown, 0, "unknown"))).isEqualTo(DENIED);
        assertThat(observer().observe(unknown).status()).isEqualTo(ObserveStock.Status.LOCATION_INELIGIBLE);
        assertThatThrownBy(() -> new Stock(resource, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(observer().observe(resource).status()).isEqualTo(ObserveStock.Status.ABSENT);
        assertThat(application.getBeansOfType(InitializeStock.class)).isEmpty();
        assertThat(application.getBeansOfType(ObserveStock.class)).isEmpty();
        assertThat(application.getBeansOfType(StockInitializationAuthority.class)).isEmpty();
        assertThat(application.getBeansOfType(Locations.class)).isEmpty();
        assertThat(application.getBeansOfType(StockPersistencePort.class)).isEmpty();
        assertThat(sql.queryForObject("""
                SELECT count(*) FROM pg_constraint
                WHERE conrelid = 'inventory.stock_initialization'::regclass AND contype = 'f'
                """, Integer.class)).isZero();
    }

    @Test
    void databaseRejectsArchivedLifecycleDirectlyWithoutApplicationEnforcement() {
        var resource = fixture();
        var association = resource.association();
        var transaction = new TransactionTemplate(transactions);
        assertThatThrownBy(() -> transaction.execute(status -> jdbc.sql("""
                INSERT INTO inventory.stock_initialization (
                  variant_reference, location_reference, product_reference, quantity, operation_id, correlation,
                  product_lifecycle, product_revision, location_evidence, actor, assignment_reference,
                  assurance_reference, decision_reference, independent_approval_required, approver, approval_reference)
                VALUES (:variant, :location, :product, :quantity, :operation, :correlation,
                  'ARCHIVED', :revision, :locationEvidence, :actor, :assignment, :assurance, :decision, true, :approver, :approval)
                """).param("variant", association.variantReference()).param("location", LOCATION)
                .param("product", association.productReference()).param("quantity", 0)
                .param("operation", UUID.randomUUID()).param("correlation", "direct-archived")
                .param("revision", "rev").param("locationEvidence", "evidence").param("actor", actor)
                .param("assignment", "assignment").param("assurance", "assurance").param("decision", "decision")
                .param("approver", approver).param("approval", "approval").update()))
                .hasMessageContaining("product_lifecycle");
        assertThat(observer().observe(resource).status()).isEqualTo(ObserveStock.Status.ABSENT);
    }

    @Test
    void requiredAuditFailureRollsBackAndLostAcknowledgementReconcilesFromFreshComposition() {
        var resource = fixture();
        var failed = intent(resource, 1, "reject-audit");
        var transaction = new TransactionTemplate(transactions);
        var initializer = initializer(transaction);
        sql.execute("ALTER TABLE inventory.stock_initialization ADD CONSTRAINT reject_test_audit CHECK (correlation <> 'reject-audit')");
        try {
            assertThat(initializer.initialize(failed)).isEqualTo(UNRESOLVED);
            assertThat(initializer.reconcile(failed)).isEqualTo(ABSENT);
            assertThat(observer().observe(resource).status()).isEqualTo(ObserveStock.Status.ABSENT);
        } finally {
            sql.execute("ALTER TABLE inventory.stock_initialization DROP CONSTRAINT reject_test_audit");
        }
        var actual = intent(resource, 7, "actual");
        var lost = new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> callback) {
                transaction.execute(callback);
                throw new TransactionSystemException("Synthetic acknowledgement loss");
            }
        };
        assertThat(initializer(lost).initialize(actual)).isEqualTo(UNRESOLVED);
        assertThat(initializer(new TransactionTemplate(transactions)).reconcile(actual)).isEqualTo(COMMITTED);
        assertThat(observer().observe(resource).stock()).isEqualTo(actual.stock());
    }

    @Test
    void competingInitializationsBlockOnDatabaseUniquenessAndCommitOnlyOneFact() throws Exception {
        var resource = fixture();
        var first = intent(resource, 2, "first");
        var second = intent(resource, 3, "second");
        var winnerPid = new CompletableFuture<Integer>();
        var contenderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var winner = initializer(instrumented(() -> {}, () -> {
            winnerPid.complete(pid());
            try {
                assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }));
        var contender = initializer(instrumented(() -> contenderPid.complete(pid()), () -> {}));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var result = executor.submit(() -> winner.initialize(first));
            try {
                int blocker = winnerPid.get(10, TimeUnit.SECONDS);
                var rival = executor.submit(() -> contender.initialize(second));
                assertBlockedBy(contenderPid.get(10, TimeUnit.SECONDS), blocker);
                release.countDown();
                assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(COMMITTED);
                assertThat(rival.get(10, TimeUnit.SECONDS)).isEqualTo(CONFLICT);
            } finally {
                release.countDown();
            }
        }
        assertThat(observer().observe(resource).stock()).isEqualTo(first.stock());
        assertThat(contender.reconcile(second)).isEqualTo(ABSENT);
    }

    private int pid() { return sql.queryForObject("SELECT pg_backend_pid()", Integer.class); }

    private void assertBlockedBy(int waiting, int blocking) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (Boolean.TRUE.equals(sql.queryForObject("SELECT ? = ANY(pg_blocking_pids(?))",
                    Boolean.class, blocking, waiting))) return;
        }
        throw new AssertionError("Expected database-observed Inventory writer blocking");
    }

    private TransactionOperations instrumented(Runnable before, Runnable after) {
        return new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> callback) {
                return new TransactionTemplate(transactions).execute(status -> {
                    before.run();
                    T result = callback.doInTransaction(status);
                    after.run();
                    return result;
                });
            }
        };
    }

    private Stock.Resource fixture() {
        var id = new ProductId("p-" + UUID.randomUUID());
        var variant = new ProductVariantId("v-" + UUID.randomUUID());
        var standard = ProductAttributeStandard.INITIAL;
        var family = ProductFamily.APPAREL;
        products.create(new CreateDraftProduct.Command(id, family, standard, false, true,
                List.of(new ProductVariant(variant, id, new VariantConfiguration(family, standard, false, true,
                        null, new ProductColour("BLACK")), null, null)), new ProductContent("Coat", "Winter"), List.of()));
        return new Stock.Resource(new InventoryResourceReference(id.value(), variant.value()), LOCATION);
    }

    private static Intent intent(Stock.Resource resource, long quantity, String correlation) {
        return new Intent(UUID.randomUUID(), new Stock(resource, quantity), correlation);
    }

    private InitializeStock initializer(TransactionOperations writes) {
        return new InitializeStock(associations, locations, context -> new Authorized(context, actor,
                Currentness.CURRENT, "assignment", "assurance", "decision", ApprovalRequirement.REQUIRED,
                new Approval(approver, true, Currentness.CURRENT, "approval", "decision")),
                new PostgresStockPersistenceAdapter(jdbc), writes, reads());
    }

    private ObserveStock observer() {
        return new ObserveStock(associations, locations, new PostgresStockPersistenceAdapter(jdbc), reads());
    }

    private TransactionTemplate reads() {
        var reads = new TransactionTemplate(transactions);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return reads;
    }
}
