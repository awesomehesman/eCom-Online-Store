package com.enterprise.fashion.ecommerce.inventory.application.usecase;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.*;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.application.query.ObserveInventoryProductAssociation;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.Lifecycle;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionOperations;

import static com.enterprise.fashion.ecommerce.inventory.application.usecase.InitializeStock.Outcome.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InitializeStockTest {
    private final Stock.Resource resource = new Stock.Resource(new InventoryResourceReference("product", "variant"), "location");
    private final Intent intent = new Intent(UUID.randomUUID(), new Stock(resource, 0), "test");
    private final LocationEvidence eligible = new LocationEvidence("location", LocationStatus.ELIGIBLE, "location-evidence");
    private final StockPersistencePort store = mock(StockPersistencePort.class);
    private final UUID actor = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();

    @Test
    void draftAndPublishedMayInitializeButArchivedAndUnknownCannot() {
        for (Lifecycle lifecycle : Lifecycle.values()) {
            when(store.insert(any())).thenReturn(true);
            var outcome = useCase(product(lifecycle), eligible, this::grant).initialize(intent);
            assertThat(outcome).isEqualTo(lifecycle == Lifecycle.ARCHIVED ? DENIED : COMMITTED);
        }
        assertThat(useCase(new ProductVariantEvidence.Unavailable(), eligible, this::grant).initialize(intent)).isEqualTo(UNAVAILABLE);
        assertThat(useCase(new ProductVariantEvidence.ProductAbsent(), eligible, this::grant).initialize(intent)).isEqualTo(DENIED);
    }

    @Test
    void rejectsMismatchedReferencesAndAdverseLocationWithoutStorage() {
        for (var association : List.of(
                new ConfirmedAssociation("other", "variant", Lifecycle.DRAFT, "rev"),
                new ConfirmedAssociation("product", "other", Lifecycle.DRAFT, "rev"))) {
            assertThat(useCase(association, eligible, this::grant).initialize(intent)).isEqualTo(INVALID);
        }
        assertThat(useCase(product(Lifecycle.DRAFT), new LocationEvidence("other", LocationStatus.ELIGIBLE, "evidence"),
                this::grant).initialize(intent)).isEqualTo(INVALID);
        assertThat(useCase(product(Lifecycle.DRAFT), new LocationEvidence("location", LocationStatus.UNKNOWN, null),
                this::grant).initialize(intent)).isEqualTo(DENIED);
        assertThat(useCase(product(Lifecycle.DRAFT), new LocationEvidence("location", LocationStatus.UNAVAILABLE, null),
                this::grant).initialize(intent)).isEqualTo(UNAVAILABLE);
        verifyNoInteractions(store);
    }

    @Test
    void authorityOutcomesAndSubstitutionFailBeforeStorage() {
        assertThat(useCase(product(Lifecycle.DRAFT), eligible, c -> new Denied()).initialize(intent)).isEqualTo(DENIED);
        assertThat(useCase(product(Lifecycle.DRAFT), eligible, c -> new Unavailable()).initialize(intent)).isEqualTo(UNAVAILABLE);
        assertThat(useCase(product(Lifecycle.DRAFT), eligible, c -> new Invalid()).initialize(intent)).isEqualTo(INVALID);
        assertThat(useCase(product(Lifecycle.DRAFT), eligible, c -> null).initialize(intent)).isEqualTo(INVALID);
        var changedIntents = List.of(
                new Intent(UUID.randomUUID(), intent.stock(), "test"),
                new Intent(intent.operation(), new Stock(resource, 1), "test"),
                new Intent(intent.operation(), new Stock(new Stock.Resource(resource.association(), "other"), 0), "test"),
                new Intent(intent.operation(), new Stock(new Stock.Resource(new InventoryResourceReference("other", "variant"),
                        "location"), 0), "test"));
        for (Intent changed : changedIntents) {
            assertThat(useCase(product(Lifecycle.DRAFT), eligible,
                    c -> grant(new Context(c.action(), changed, c.product(), c.location()))).initialize(intent)).isEqualTo(INVALID);
        }
        assertThat(useCase(product(Lifecycle.DRAFT), eligible, c ->
                grant(new Context(Action.RECONCILE, c.intent(), c.product(), c.location()))).initialize(intent)).isEqualTo(INVALID);
        assertThat(useCase(product(Lifecycle.DRAFT), eligible, c -> grant(new Context(c.action(), c.intent(),
                product(Lifecycle.PUBLISHED), c.location()))).initialize(intent)).isEqualTo(INVALID);
        assertThat(useCase(product(Lifecycle.DRAFT), eligible, c -> grant(new Context(c.action(), c.intent(),
                c.product(), new LocationEvidence("location", LocationStatus.ELIGIBLE, "other")))).initialize(intent))
                .isEqualTo(INVALID);
        verifyNoInteractions(store);
    }

    @Test
    void verifiesAssignmentAssuranceCurrentnessAndEligibleIndependentApproval() {
        for (StockInitializationAuthority authority : List.<StockInitializationAuthority>of(
                c -> new Authorized(c, actor, Currentness.STALE, "assignment", "assurance", "decision", ApprovalRequirement.NOT_REQUIRED, null),
                c -> new Authorized(c, actor, Currentness.REVOKED, "assignment", "assurance", "decision", ApprovalRequirement.NOT_REQUIRED, null),
                c -> new Authorized(c, actor, Currentness.CURRENT, null, "assurance", "decision", ApprovalRequirement.NOT_REQUIRED, null),
                c -> new Authorized(c, actor, Currentness.CURRENT, "assignment", null, "decision", ApprovalRequirement.NOT_REQUIRED, null),
                c -> new Authorized(c, actor, Currentness.CURRENT, "assignment", "assurance", "decision", ApprovalRequirement.UNRESOLVED, null),
                c -> withApproval(c, null),
                c -> withApproval(c, new Approval(actor, true, Currentness.CURRENT, "approval", "decision")),
                c -> withApproval(c, new Approval(approver, false, Currentness.CURRENT, "approval", "decision")),
                c -> withApproval(c, new Approval(approver, true, Currentness.REVOKED, "approval", "decision")),
                c -> withApproval(c, new Approval(approver, true, Currentness.CURRENT, "approval", "other")))) {
            assertThat(useCase(product(Lifecycle.DRAFT), eligible, authority).initialize(intent)).isEqualTo(INVALID);
        }
        verifyNoInteractions(store);
    }

    @Test
    void reconciliationIsProtectedAndDistinguishesAbsentConflictAndUnavailable() {
        assertThat(useCase(product(Lifecycle.DRAFT), eligible, c -> new Denied()).reconcile(intent)).isEqualTo(DENIED);
        verifyNoInteractions(store);
        var useCase = useCase(product(Lifecycle.ARCHIVED), eligible, this::grant);
        when(store.findOperation(intent.operation())).thenReturn(Optional.empty());
        assertThat(useCase.reconcile(intent)).isEqualTo(ABSENT);
        when(store.findOperation(intent.operation())).thenReturn(Optional.of(intent));
        assertThat(useCase.reconcile(intent)).isEqualTo(COMMITTED);
        when(store.findOperation(intent.operation())).thenReturn(Optional.of(
                new Intent(intent.operation(), new Stock(resource, 2), "test")));
        assertThat(useCase.reconcile(intent)).isEqualTo(CONFLICT);
        when(store.findOperation(intent.operation())).thenThrow(new DataAccessResourceFailureException("unavailable"));
        assertThat(useCase.reconcile(intent)).isEqualTo(UNAVAILABLE);
    }

    @Test
    void reconciliationRejectsMalformedPersistedEvidenceWithoutConfirmingAbsenceOrCommitment() {
        var malformedStore = mock(StockPersistencePort.class);
        when(malformedStore.findOperation(intent.operation())).thenThrow(new IllegalArgumentException("malformed"));
        var malformedUseCase = new InitializeStock(new ObserveInventoryProductAssociation((p, v) -> product(Lifecycle.ARCHIVED)),
                l -> eligible, this::grant, malformedStore, TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction());
        assertThat(malformedUseCase.reconcile(intent)).isEqualTo(INVALID);

        var inconsistentStore = mock(StockPersistencePort.class);
        when(inconsistentStore.findOperation(intent.operation())).thenThrow(new IllegalStateException("inconsistent"));
        var inconsistentUseCase = new InitializeStock(new ObserveInventoryProductAssociation((p, v) -> product(Lifecycle.ARCHIVED)),
                l -> eligible, this::grant, inconsistentStore, TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction());
        assertThat(inconsistentUseCase.reconcile(intent)).isEqualTo(INVALID);
    }

    private InitializeStock useCase(ProductVariantEvidence.Result evidence, LocationEvidence location,
            StockInitializationAuthority authority) {
        var transaction = TransactionOperations.withoutTransaction();
        return new InitializeStock(new ObserveInventoryProductAssociation((p, v) -> evidence),
                l -> location, authority, store, transaction, transaction);
    }

    private ConfirmedAssociation product(Lifecycle lifecycle) {
        return new ConfirmedAssociation("product", "variant", lifecycle, "revision");
    }

    private Authorized grant(Context context) {
        return withApproval(context, new Approval(approver, true, Currentness.CURRENT, "approval", "decision"));
    }

    private Authorized withApproval(Context context, Approval approval) {
        return new Authorized(context, actor, Currentness.CURRENT, "assignment", "assurance", "decision",
                ApprovalRequirement.REQUIRED, approval);
    }
}
