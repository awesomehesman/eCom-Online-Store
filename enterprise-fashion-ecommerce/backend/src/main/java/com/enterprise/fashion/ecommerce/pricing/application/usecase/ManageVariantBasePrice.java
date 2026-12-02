package com.enterprise.fashion.ecommerce.pricing.application.usecase;

import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.pricing.application.api.ControlledBasePriceObservation;
import com.enterprise.fashion.ecommerce.pricing.application.api.ControlledBasePriceObservation.Result;
import com.enterprise.fashion.ecommerce.pricing.application.api.ControlledBasePriceObservation.State;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Authorized;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Intent;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceOperationAuditPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePricePersistencePort;
import com.enterprise.fashion.ecommerce.pricing.domain.model.SelectVariantBasePrice;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated composition only. Product observation and authority precede the owner-local write. */
public final class ManageVariantBasePrice {
    public enum Mutation { COMMITTED, DENIED, UNAVAILABLE, INVALID, CONFLICT, UNRESOLVED }
    public enum Observation { COMMITTED, ABSENT, CONFLICT, UNAVAILABLE }
    public enum PriceState {
        PRESENT, ABSENT, HISTORICAL, UNPROVEN, INCONSISTENT, CONFLICT, PRODUCT_ABSENT,
        VARIANT_NOT_ASSOCIATED, UNAVAILABLE
    }
    public record CurrentPrice(PriceState state, VariantBasePriceAssignment price, boolean withdrawn) {
        public CurrentPrice(PriceState state, VariantBasePriceAssignment price) {
            this(state, price, false);
        }
    }

    private final ProductVariantEvidence products;
    private final BasePriceAuthorizationPort authority;
    private final BasePricePersistencePort prices;
    private final BasePriceOperationAuditPort audit;
    private final TransactionOperations writes;
    private final TransactionOperations reads;

    public ManageVariantBasePrice(ProductVariantEvidence products, BasePriceAuthorizationPort authority,
            BasePricePersistencePort prices, BasePriceOperationAuditPort audit,
            TransactionOperations writes, TransactionOperations reads) {
        this.products = Objects.requireNonNull(products);
        this.authority = Objects.requireNonNull(authority);
        this.prices = Objects.requireNonNull(prices);
        this.audit = Objects.requireNonNull(audit);
        this.writes = Objects.requireNonNull(writes);
        this.reads = Objects.requireNonNull(reads);
    }

    public Mutation execute(Intent intent) {
        boundary();
        Objects.requireNonNull(intent);
        var subject = intent.subject();
        Authorized grant;
        try {
            switch (products.observe(subject.productReference(), subject.variantReference())) {
                case null -> { return Mutation.INVALID; }
                case ProductVariantEvidence.Invalid ignored -> { return Mutation.INVALID; }
                case ProductVariantEvidence.Unavailable ignored -> { return Mutation.UNAVAILABLE; }
                case ProductVariantEvidence.ProductAbsent ignored -> { return Mutation.DENIED; }
                case ProductVariantEvidence.VariantNotAssociated ignored -> { return Mutation.DENIED; }
                case ConfirmedAssociation association -> {
                    if (!matches(subject, association)) return Mutation.INVALID;
                    if (association.lifecycle() == ProductVariantEvidence.Lifecycle.ARCHIVED
                            && intent.action() != BasePriceAuthorizationPort.Action.WITHDRAW) return Mutation.DENIED;
                    switch (authority.authorize(intent, association)) {
                        case null -> { return Mutation.INVALID; }
                        case BasePriceAuthorizationPort.Invalid ignored -> { return Mutation.INVALID; }
                        case BasePriceAuthorizationPort.Denied ignored -> { return Mutation.DENIED; }
                        case BasePriceAuthorizationPort.Unavailable ignored -> { return Mutation.UNAVAILABLE; }
                        case Authorized allowed -> grant = allowed;
                    }
                    if (!intent.equals(grant.intent()) || !association.equals(grant.association())
                            || !grant.validContext()) {
                        return Mutation.INVALID;
                    }
                }
            }
        } catch (DataAccessException | TransactionException unavailable) {
            return Mutation.UNAVAILABLE;
        }
        try {
            return Objects.requireNonNull(writes.execute(status -> {
                if (audit.find(intent.operation()).isPresent()) return Mutation.CONFLICT;
                switch (intent.action()) {
                    case INITIALIZE -> prices.initialize(subject, intent.revision(), intent.money());
                    case REPLACE -> {
                        if (!audit.isCurrentAssignment(intent)) return Mutation.CONFLICT;
                        prices.replace(subject, intent.expectedRevision(), intent.revision(), intent.money());
                    }
                    case WITHDRAW -> prices.withdraw(subject, intent.expectedRevision(), intent.revision());
                }
                audit.append(grant);
                return Mutation.COMMITTED;
            }));
        } catch (BasePricePersistencePort.RevisionConflict | DuplicateKeyException conflict) {
            return Mutation.CONFLICT;
        } catch (DataAccessException | TransactionException uncertain) {
            return Mutation.UNRESOLVED;
        }
    }

    public Observation observeOperation(Intent original) {
        boundary();
        Objects.requireNonNull(original);
        try {
            return Objects.requireNonNull(reads.execute(status -> audit.find(original.operation())
                    .map(found -> original.equals(found) ? Observation.COMMITTED : Observation.CONFLICT)
                    .orElse(Observation.ABSENT)));
        } catch (DataAccessException | TransactionException unavailable) {
            return Observation.UNAVAILABLE;
        }
    }

    public ControlledBasePriceObservation controlledObservation() {
        return (product, variant) -> {
            CurrentPrice current = observeCurrent(new Subject(product, variant));
            State state = switch (current.state()) {
                case PRESENT -> State.CURRENT;
                case ABSENT, PRODUCT_ABSENT, VARIANT_NOT_ASSOCIATED -> State.MISSING;
                case HISTORICAL -> current.withdrawn() ? State.WITHDRAWN : State.HISTORICAL;
                case UNPROVEN -> State.UNPROVEN;
                case INCONSISTENT, CONFLICT -> State.INCONSISTENT;
                case UNAVAILABLE -> State.UNAVAILABLE;
            };
            if (state != State.CURRENT) return new Result(state, null, null);
            var money = current.price().money();
            return new Result(state, money.amount(), money.currency().code());
        };
    }

    public CurrentPrice observeCurrent(Subject subject) {
        boundary();
        Objects.requireNonNull(subject);
        try {
            var observation = products.observe(subject.productReference(), subject.variantReference());
            if (observation instanceof ProductVariantEvidence.Unavailable) return state(PriceState.UNAVAILABLE);
            if (observation instanceof ProductVariantEvidence.ProductAbsent) return state(PriceState.PRODUCT_ABSENT);
            if (observation instanceof ProductVariantEvidence.VariantNotAssociated) return state(PriceState.VARIANT_NOT_ASSOCIATED);
            if (!(observation instanceof ConfirmedAssociation association) || !matches(subject, association)) {
                return state(PriceState.INCONSISTENT);
            }
            return reads.execute(status -> switch (new SelectVariantBasePrice().select(subject, prices.load(subject))) {
                case SelectVariantBasePrice.Missing ignored -> state(PriceState.ABSENT);
                case SelectVariantBasePrice.Historical history -> new CurrentPrice(PriceState.HISTORICAL, null,
                        history.states().contains(VariantBasePriceAssignment.State.WITHDRAWN));
                case SelectVariantBasePrice.Invalid ignored -> state(PriceState.INCONSISTENT);
                case SelectVariantBasePrice.Conflict ignored -> state(PriceState.CONFLICT);
                case SelectVariantBasePrice.Selected selected -> proven(subject, selected.assignment());
            });
        } catch (DataAccessException | TransactionException unavailable) {
            return state(PriceState.UNAVAILABLE);
        } catch (IllegalStateException inconsistent) {
            return state(PriceState.INCONSISTENT);
        }
    }

    private CurrentPrice proven(Subject subject, VariantBasePriceAssignment price) {
        UUID operation;
        try {
            operation = UUID.fromString(price.revision());
        } catch (IllegalArgumentException legacy) {
            return state(PriceState.UNPROVEN);
        }
        var commitment = audit.find(operation);
        if (commitment.isEmpty()) return state(PriceState.UNPROVEN);
        Intent intent = commitment.orElseThrow();
        if (!intent.subject().equals(subject) || !intent.revision().equals(price.revision())
                || !price.money().equals(intent.money())) return state(PriceState.INCONSISTENT);
        return new CurrentPrice(PriceState.PRESENT, price);
    }

    private static CurrentPrice state(PriceState state) { return new CurrentPrice(state, null); }

    private static boolean matches(Subject subject, ConfirmedAssociation association) {
        return subject.productReference().equals(association.productReference())
                && subject.variantReference().equals(association.variantReference());
    }

    private static void boundary() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Controlled Pricing must own its transaction boundary");
        }
    }
}
