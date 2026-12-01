package com.enterprise.fashion.ecommerce.pricing.adapter.out.persistence;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.enterprise.fashion.ecommerce.pricing.application.persistence.BasePricePersistenceService;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Action;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.ActorEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.ApprovalEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.ApprovalRequirement;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Currentness;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Authorized;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Intent;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceOperationAuditPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePricePersistencePort;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice.Mutation;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice.Observation;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice.PriceState;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Currency;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Money;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.Lifecycle;
import com.enterprise.fashion.ecommerce.product.application.usecase.CreateDraftProduct;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductAttributeStandard;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductColour;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductContent;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductFamily;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductVariant;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductVariantId;
import com.enterprise.fashion.ecommerce.product.domain.model.VariantConfiguration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@SpringBootTest
@Testcontainers
class ControlledBasePriceManagementIntegrationTest {
    @Container @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    @Autowired BasePricePersistencePort prices;
    @Autowired BasePriceOperationAuditPort audit;
    @Autowired BasePricePersistenceService internalPrices;
    @Autowired PlatformTransactionManager manager;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationContext application;
    @Autowired CreateDraftProduct createProduct;
    @Autowired ProductVariantEvidence realProducts;

    private final Subject subject = new Subject("p-" + UUID.randomUUID(), "v-" + UUID.randomUUID());
    private final UUID actor = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();

    @Test
    void commitsExactIntentAuditAndHistoryAndKeepsNormalStartupUnwired() {
        var useCase = controlled(Lifecycle.DRAFT, this::grant, new TransactionTemplate(manager));
        var initial = intent(Action.INITIALIZE, null, "10.1234567890123");
        assertThat(application.getBeansOfType(ManageVariantBasePrice.class)).isEmpty();
        assertThat(application.getBeansOfType(BasePriceAuthorizationPort.class)).isEmpty();
        assertThat(useCase.observeCurrent(subject).state()).isEqualTo(PriceState.ABSENT);
        assertThat(useCase.execute(initial)).isEqualTo(Mutation.COMMITTED);
        assertThat(useCase.observeCurrent(subject).price().money()).isEqualTo(initial.money());
        assertThat(useCase.execute(initial)).isEqualTo(Mutation.CONFLICT);
        var changed = new Intent(initial.operation(), subject, Action.INITIALIZE, null,
                money("11"), initial.correlation());
        assertThat(useCase.observeOperation(changed)).isEqualTo(Observation.CONFLICT);
        var replace = intent(Action.REPLACE, initial.revision(), "11");
        assertThat(useCase.execute(replace)).isEqualTo(Mutation.COMMITTED);
        assertThat(useCase.observeOperation(initial)).isEqualTo(Observation.COMMITTED);
        assertThat(useCase.observeCurrent(subject).price().revision()).isEqualTo(replace.revision());
        assertThat(jdbc.queryForObject("SELECT actor FROM pricing.base_price_operation_audit WHERE operation_id = ?",
                UUID.class, replace.operation())).isEqualTo(actor);
        var context = jdbc.queryForMap("""
                SELECT decision_reference, assignment_reference, assurance_reference, approval_reference, approver
                  FROM pricing.base_price_operation_audit WHERE operation_id = ?
                """, replace.operation());
        assertThat(context).containsEntry("decision_reference", "controlled-decision")
                .containsEntry("assignment_reference", "controlled-assignment")
                .containsEntry("assurance_reference", "controlled-assurance")
                .containsEntry("approval_reference", "controlled-approval").containsEntry("approver", approver);
        assertThatThrownBy(() -> jdbc.update("UPDATE pricing.base_price_operation_audit SET correlation = 'changed' WHERE operation_id = ?",
                replace.operation()));
        var withdrawal = intent(Action.WITHDRAW, replace.revision(), null);
        var archived = controlled(Lifecycle.ARCHIVED, this::grant, new TransactionTemplate(manager));
        assertThat(archived.execute(withdrawal)).isEqualTo(Mutation.COMMITTED);
        assertThat(useCase.observeCurrent(subject).state()).isEqualTo(PriceState.HISTORICAL);
        assertThat(useCase.execute(intent(Action.REPLACE, withdrawal.revision(), "12"))).isEqualTo(Mutation.CONFLICT);
        assertThat(internalPrices.load(subject)).hasSize(3);
    }

    @Test
    void usesRealExportedProductAssociationAndRejectsCrossProductTarget() {
        var id = new ProductId(subject.productReference());
        var standard = ProductAttributeStandard.INITIAL;
        var family = ProductFamily.APPAREL;
        var variant = new ProductVariant(new ProductVariantId(subject.variantReference()), id,
                new VariantConfiguration(family, standard, false, true, null, new ProductColour("BLACK")),
                null, null);
        createProduct.create(new CreateDraftProduct.Command(id, family, standard, false, true,
                List.of(variant), new ProductContent("Coat", "Winter coat"), List.of()));
        var useCase = controlled(realProducts, this::grant, new TransactionTemplate(manager));
        var wrong = new Intent(UUID.randomUUID(), new Subject("other-" + UUID.randomUUID(),
                subject.variantReference()), Action.INITIALIZE, null, money("9"), "wrong-product");
        assertThat(useCase.execute(wrong)).isEqualTo(Mutation.DENIED);
        assertThat(useCase.observeOperation(wrong)).isEqualTo(Observation.ABSENT);
        var exact = intent(Action.INITIALIZE, null, "9");
        assertThat(useCase.execute(exact)).isEqualTo(Mutation.COMMITTED);
        assertThat(useCase.observeCurrent(subject).price().subject()).isEqualTo(subject);
    }

    @Test
    void rejectsUnprovenAuthorityAndDoesNotPromoteLegacyHistory() {
        var initial = intent(Action.INITIALIZE, null, "8");
        assertThat(controlled(Lifecycle.ARCHIVED, this::grant, new TransactionTemplate(manager)).execute(initial))
                .isEqualTo(Mutation.DENIED);
        assertThat(controlled(Lifecycle.DRAFT, (i, a) -> grant(i, a, actor),
                new TransactionTemplate(manager)).execute(initial)).isEqualTo(Mutation.INVALID);
        assertThat(controlled(Lifecycle.DRAFT, (i, a) -> new BasePriceAuthorizationPort.Unavailable(),
                new TransactionTemplate(manager)).execute(initial)).isEqualTo(Mutation.UNAVAILABLE);
        var useCase = controlled(Lifecycle.DRAFT, this::grant, new TransactionTemplate(manager));
        assertThat(useCase.observeOperation(initial)).isEqualTo(Observation.ABSENT);
        internalPrices.initialize(subject, "legacy", money("8"));
        assertThat(useCase.observeCurrent(subject).state()).isEqualTo(PriceState.UNPROVEN);
    }

    @Test
    void requiredAuditFailureRollsBackAndLostCommitAcknowledgementReconciles() {
        var initial = intent(Action.INITIALIZE, null, "9");
        var writes = new TransactionTemplate(manager);
        var useCase = controlled(Lifecycle.PUBLISHED, this::grant, writes);
        jdbc.execute("ALTER TABLE pricing.base_price_operation_audit ADD CONSTRAINT reject_controlled_fixture "
                + "CHECK (correlation <> 'reject-audit')");
        try {
            var rejected = new Intent(initial.operation(), subject, initial.action(), null, initial.money(), "reject-audit");
            assertThat(useCase.execute(rejected)).isEqualTo(Mutation.UNRESOLVED);
            assertThat(internalPrices.load(subject)).isEmpty();
            assertThat(useCase.observeOperation(rejected)).isEqualTo(Observation.ABSENT);
        } finally {
            jdbc.execute("ALTER TABLE pricing.base_price_operation_audit DROP CONSTRAINT reject_controlled_fixture");
        }
        var lost = new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> callback) {
                writes.execute(callback);
                throw new TransactionSystemException("Synthetic lost acknowledgement");
            }
        };
        assertThat(controlled(Lifecycle.PUBLISHED, this::grant, lost).execute(initial)).isEqualTo(Mutation.UNRESOLVED);
        var reconstructed = controlled(Lifecycle.PUBLISHED, this::grant, new TransactionTemplate(manager));
        assertThat(reconstructed.observeOperation(initial)).isEqualTo(Observation.COMMITTED);
        assertThat(reconstructed.observeCurrent(subject).price().revision()).isEqualTo(initial.revision());
    }

    @Test
    void rejectsRetrospectiveProvenanceForUuidCompatibleLegacyRevision() {
        var initial = intent(Action.INITIALIZE, null, "9");
        internalPrices.initialize(subject, initial.revision(), initial.money());
        var association = new ConfirmedAssociation(subject.productReference(), subject.variantReference(),
                Lifecycle.DRAFT, "product-revision");
        var authorization = grant(initial, association);
        assertThatThrownBy(() -> new TransactionTemplate(manager)
                .executeWithoutResult(status -> audit.append(authorization)))
                .hasMessageContaining("exact effect inserted in this transaction");
        var observer = controlled(Lifecycle.DRAFT, this::grant, new TransactionTemplate(manager));
        assertThat(observer.observeOperation(initial)).isEqualTo(Observation.ABSENT);
        assertThat(observer.observeCurrent(subject).state()).isEqualTo(PriceState.UNPROVEN);
        assertThat(internalPrices.load(subject)).hasSize(1);
    }

    @Test
    void incompatibleAuditActionCannotClaimEvenSameTransactionRevision() {
        var initial = intent(Action.INITIALIZE, null, "9");
        var incompatible = new Intent(initial.operation(), subject, Action.REPLACE, "prior",
                initial.money(), initial.correlation());
        var association = new ConfirmedAssociation(subject.productReference(), subject.variantReference(),
                Lifecycle.DRAFT, "product-revision");
        var authorization = grant(incompatible, association);
        assertThatThrownBy(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
            prices.initialize(subject, initial.revision(), initial.money());
            audit.append(authorization);
        })).hasMessageContaining("exact effect inserted in this transaction");
        assertThat(internalPrices.load(subject)).isEmpty();
    }

    @Test
    void unrepresentablePostgresAmountRollsBackSubjectAndAudit() {
        var useCase = controlled(Lifecycle.DRAFT, this::grant, new TransactionTemplate(manager));
        var initial = intent(Action.INITIALIZE, null, "1E+131072");
        assertThat(useCase.execute(initial)).isEqualTo(Mutation.UNRESOLVED);
        assertThat(useCase.observeOperation(initial)).isEqualTo(Observation.ABSENT);
        assertThat(internalPrices.load(subject)).isEmpty();
    }

    @Test
    void competingReplacementsWithSameExpectedHeadCommitOneOperation() throws Exception {
        var useCase = controlled(Lifecycle.DRAFT, this::grant, new TransactionTemplate(manager));
        var initial = intent(Action.INITIALIZE, null, "9");
        assertThat(useCase.execute(initial)).isEqualTo(Mutation.COMMITTED);
        var winnerPid = new CompletableFuture<Integer>();
        var contenderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var winner = controlled(Lifecycle.DRAFT, this::grant, instrumentedWrites(() -> {}, () -> {
            winnerPid.complete(backendPid());
            await(release);
        }));
        var contender = controlled(Lifecycle.DRAFT, this::grant,
                instrumentedWrites(() -> contenderPid.complete(backendPid()), () -> {}));
        var left = intent(Action.REPLACE, initial.revision(), "10");
        var right = intent(Action.REPLACE, initial.revision(), "11");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> winner.execute(left));
            try {
                int blocker = winnerPid.get(10, TimeUnit.SECONDS);
                var second = executor.submit(() -> contender.execute(right));
                assertBlockedBy(contenderPid.get(10, TimeUnit.SECONDS), blocker);
                release.countDown();
                assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(Mutation.COMMITTED);
                assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(Mutation.CONFLICT);
            } finally {
                release.countDown();
            }
        }
        assertThat(useCase.observeOperation(left)).isEqualTo(Observation.COMMITTED);
        assertThat(useCase.observeOperation(right)).isEqualTo(Observation.ABSENT);
        assertThat(internalPrices.load(subject)).hasSize(2);
    }

    private TransactionOperations instrumentedWrites(Runnable before, Runnable after) {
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

    private int backendPid() {
        return jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
    }

    private void assertBlockedBy(int waiting, int blocking) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT ? = ANY(pg_blocking_pids(?))",
                    Boolean.class, blocking, waiting))) return;
        }
        throw new AssertionError("Expected PostgreSQL to report the competing Pricing writer blocked");
    }

    private static void await(CountDownLatch release) {
        try {
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private Authorized grant(Intent intent, ConfirmedAssociation association) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        return grant(intent, association, approver);
    }

    private Authorized grant(Intent intent, ConfirmedAssociation association, UUID approvingPrincipal) {
        return new Authorized(intent, association, new ActorEvidence(actor, Currentness.CURRENT,
                "controlled-assignment", "controlled-assurance"), "controlled-decision", ApprovalRequirement.REQUIRED,
                new ApprovalEvidence(approvingPrincipal, true, Currentness.CURRENT, "controlled-approval", "controlled-decision"));
    }

    private ManageVariantBasePrice controlled(Lifecycle lifecycle, BasePriceAuthorizationPort authority,
            TransactionOperations writes) {
        ProductVariantEvidence products = (product, variant) -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new ConfirmedAssociation(subject.productReference(), subject.variantReference(), lifecycle, "product-revision");
        };
        return controlled(products, authority, writes);
    }

    private ManageVariantBasePrice controlled(ProductVariantEvidence products, BasePriceAuthorizationPort authority,
            TransactionOperations writes) {
        var reads = new TransactionTemplate(manager);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return new ManageVariantBasePrice(products, authority, prices, audit, writes, reads);
    }

    private Intent intent(Action action, String expected, String amount) {
        return new Intent(UUID.randomUUID(), subject, action, expected, amount == null ? null : money(amount), "controlled-test");
    }

    private static Money money(String amount) { return new Money(new BigDecimal(amount), Currency.ZAR); }
}
