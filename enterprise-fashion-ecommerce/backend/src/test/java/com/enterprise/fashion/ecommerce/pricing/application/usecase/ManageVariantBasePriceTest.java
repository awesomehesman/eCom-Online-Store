package com.enterprise.fashion.ecommerce.pricing.application.usecase;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Action;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.ActorEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.ApprovalEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.ApprovalRequirement;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Authorized;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Currentness;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Intent;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceOperationAuditPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePricePersistencePort;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice.Mutation;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice.PriceState;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Currency;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Money;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.State;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.Lifecycle;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ManageVariantBasePriceTest {
    private final Subject subject = new Subject("product", "variant");
    private final UUID actor = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();
    private final BasePricePersistencePort prices = mock(BasePricePersistencePort.class);
    private final BasePriceOperationAuditPort audit = mock(BasePriceOperationAuditPort.class);
    private final ConfirmedAssociation draft = association(Lifecycle.DRAFT);

    @Test
    void actionLifecycleMatrixAllowsDraftAndPublishedAndOnlyArchivedWithdrawal() {
        for (var lifecycle : Lifecycle.values()) {
            for (var action : Action.values()) {
                var intent = intent(action);
                when(audit.isCurrentAssignment(intent)).thenReturn(true);
                var useCase = useCase(association(lifecycle), this::grant);
                assertThat(useCase.execute(intent)).as("%s %s", lifecycle, action)
                        .isEqualTo(lifecycle == Lifecycle.ARCHIVED && action != Action.WITHDRAW
                                ? Mutation.DENIED : Mutation.COMMITTED);
            }
        }
    }

    @Test
    void preservesAuthorityFailuresWithoutCallingPricing() {
        var intent = intent(Action.REPLACE);
        assertThat(useCase(draft, (i, a) -> new BasePriceAuthorizationPort.Denied()).execute(intent)).isEqualTo(Mutation.DENIED);
        assertThat(useCase(draft, (i, a) -> new BasePriceAuthorizationPort.Unavailable()).execute(intent)).isEqualTo(Mutation.UNAVAILABLE);
        assertThat(useCase(draft, (i, a) -> new BasePriceAuthorizationPort.Invalid()).execute(intent)).isEqualTo(Mutation.INVALID);
        assertThat(useCase(draft, (i, a) -> null).execute(intent)).isEqualTo(Mutation.INVALID);
        verifyNoInteractions(prices, audit);
    }

    @Test
    void rejectsSubstitutedActionAmountPairHeadOperationAndObservation() {
        var intent = intent(Action.REPLACE);
        var substituted = List.of(
                new Intent(intent.operation(), subject, Action.INITIALIZE, null, intent.money(), intent.correlation()),
                new Intent(intent.operation(), subject, intent.action(), "head", money("11"), intent.correlation()),
                new Intent(intent.operation(), new Subject("other", "variant"), intent.action(), "head", intent.money(), intent.correlation()),
                new Intent(intent.operation(), new Subject("product", "other"), intent.action(), "head", intent.money(), intent.correlation()),
                new Intent(intent.operation(), subject, intent.action(), "other", intent.money(), intent.correlation()),
                new Intent(UUID.randomUUID(), subject, intent.action(), "head", intent.money(), intent.correlation()));
        for (var substitute : substituted) {
            assertThat(useCase(draft, (i, a) -> grant(substitute, a)).execute(intent)).isEqualTo(Mutation.INVALID);
        }
        assertThat(useCase(draft, (i, a) -> grant(i, association(Lifecycle.PUBLISHED))).execute(intent))
                .isEqualTo(Mutation.INVALID);
        verifyNoInteractions(prices, audit);
    }

    @Test
    void requiresCurrentAssuredActorAndBoundEligibleIndependentApprover() {
        var intent = intent(Action.INITIALIZE);
        var valid = grant(intent, draft);
        var invalid = List.of(
                authorization(valid, null, ApprovalRequirement.REQUIRED, valid.approval()),
                authorization(valid, new ActorEvidence(actor, Currentness.STALE, "assignment", "assurance"),
                        ApprovalRequirement.REQUIRED, valid.approval()),
                authorization(valid, new ActorEvidence(actor, Currentness.REVOKED, "assignment", "assurance"),
                        ApprovalRequirement.REQUIRED, valid.approval()),
                authorization(valid, new ActorEvidence(actor, Currentness.CURRENT, "assignment", null),
                        ApprovalRequirement.REQUIRED, valid.approval()),
                authorization(valid, valid.actor(), ApprovalRequirement.UNRESOLVED, null),
                authorization(valid, valid.actor(), ApprovalRequirement.REQUIRED, null),
                withApproval(valid, new ApprovalEvidence(actor, true, Currentness.CURRENT, "approval", "decision")),
                withApproval(valid, new ApprovalEvidence(approver, false, Currentness.CURRENT, "approval", "decision")),
                withApproval(valid, new ApprovalEvidence(approver, true, Currentness.REVOKED, "approval", "decision")),
                withApproval(valid, new ApprovalEvidence(approver, true, Currentness.CURRENT, "approval", "other")));
        for (var rejected : invalid) {
            assertThat(useCase(draft, (i, a) -> rejected).execute(intent)).isEqualTo(Mutation.INVALID);
        }
        verifyNoInteractions(prices, audit);
        assertThat(useCase(draft, (i, a) -> authorization(valid, valid.actor(), ApprovalRequirement.NOT_REQUIRED, null))
                .execute(intent)).isEqualTo(Mutation.COMMITTED);
    }

    @Test
    void rejectsInvalidAmountsWithoutWrites() {
        assertThatThrownBy(() -> new Intent(UUID.randomUUID(), subject, Action.INITIALIZE, null, money("0"), "test"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(prices, audit);
    }

    @Test
    void preservesUpstreamAndPricingObservationDistinctions() {
        assertThat(useCase(new ProductVariantEvidence.ProductAbsent(), this::grant).observeCurrent(subject).state())
                .isEqualTo(PriceState.PRODUCT_ABSENT);
        assertThat(useCase(new ProductVariantEvidence.VariantNotAssociated(), this::grant).observeCurrent(subject).state())
                .isEqualTo(PriceState.VARIANT_NOT_ASSOCIATED);
        assertThat(useCase(new ProductVariantEvidence.Unavailable(), this::grant).observeCurrent(subject).state())
                .isEqualTo(PriceState.UNAVAILABLE);
        verifyNoInteractions(prices, audit);

        var useCase = useCase(draft, this::grant);
        var intent = intent(Action.INITIALIZE);
        var current = assignment(intent.revision(), State.CURRENT);
        when(prices.load(subject)).thenReturn(List.of(), List.of(assignment("old", State.WITHDRAWN)),
                List.of(current), List.of(current), List.of(current, assignment("other", State.CURRENT)),
                List.of(assignment("same", State.OBSOLETE), assignment("same", State.WITHDRAWN)));
        when(audit.find(intent.operation())).thenReturn(Optional.empty(), Optional.of(intent));
        for (var state : List.of(PriceState.ABSENT, PriceState.HISTORICAL, PriceState.UNPROVEN,
                PriceState.PRESENT, PriceState.CONFLICT, PriceState.INCONSISTENT)) {
            assertThat(useCase.observeCurrent(subject).state()).isEqualTo(state);
        }
    }

    private ManageVariantBasePrice useCase(ProductVariantEvidence.Result result, BasePriceAuthorizationPort authority) {
        var noTransaction = TransactionOperations.withoutTransaction();
        return new ManageVariantBasePrice((p, v) -> result, authority, prices, audit, noTransaction, noTransaction);
    }

    private Intent intent(Action action) {
        return new Intent(UUID.randomUUID(), subject, action, action == Action.INITIALIZE ? null : "head",
                action == Action.WITHDRAW ? null : money("10"), "test");
    }

    private ConfirmedAssociation association(Lifecycle lifecycle) {
        return new ConfirmedAssociation("product", "variant", lifecycle, "representation");
    }

    private Authorized grant(Intent intent, ConfirmedAssociation association) {
        return new Authorized(intent, association, new ActorEvidence(actor, Currentness.CURRENT, "assignment", "assurance"),
                "decision", ApprovalRequirement.REQUIRED, new ApprovalEvidence(approver, true, Currentness.CURRENT,
                "approval", "decision"));
    }

    private static Authorized withApproval(Authorized original, ApprovalEvidence approval) {
        return authorization(original, original.actor(), ApprovalRequirement.REQUIRED, approval);
    }

    private static Authorized authorization(Authorized original, ActorEvidence actor, ApprovalRequirement requirement,
            ApprovalEvidence approval) {
        return new Authorized(original.intent(), original.association(), actor, original.decisionReference(), requirement, approval);
    }

    private VariantBasePriceAssignment assignment(String revision, State state) {
        return new VariantBasePriceAssignment(subject, revision, money("10"), state);
    }

    private static Money money(String amount) { return new Money(new BigDecimal(amount), Currency.ZAR); }
}
