package com.enterprise.fashion.ecommerce.inventory.application.usecase;

import java.util.Objects;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.*;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.application.query.ObserveInventoryProductAssociation;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicit owner-local initialization and separately authorized committed-state reconciliation. */
public final class InitializeStock {
    public enum Outcome { COMMITTED, REPLAYED, ABSENT, CONFLICT, DENIED, INVALID, UNAVAILABLE, UNRESOLVED }

    private final ObserveInventoryProductAssociation products;
    private final Locations locations;
    private final StockInitializationAuthority authority;
    private final StockPersistencePort store;
    private final TransactionOperations writes;
    private final TransactionOperations reads;

    public InitializeStock(ObserveInventoryProductAssociation products, Locations locations,
            StockInitializationAuthority authority, StockPersistencePort store,
            TransactionOperations writes, TransactionOperations reads) {
        this.products = Objects.requireNonNull(products);
        this.locations = Objects.requireNonNull(locations);
        this.authority = Objects.requireNonNull(authority);
        this.store = Objects.requireNonNull(store);
        this.writes = Objects.requireNonNull(writes);
        this.reads = Objects.requireNonNull(reads);
    }

    public Outcome initialize(Intent intent) { return execute(intent, Action.INITIALIZE); }
    public Outcome reconcile(Intent intent) { return execute(intent, Action.RECONCILE); }

    private Outcome execute(Intent intent, Action action) {
        Objects.requireNonNull(intent);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Stock initialization must own its transaction");
        }
        Authorized grant;
        try {
            var resource = intent.stock().resource();
            var association = products.observe(resource.association());
            if (association instanceof ObserveInventoryProductAssociation.NotConfirmed failure) {
                return switch (failure.product()) {
                    case ProductVariantEvidence.Unavailable ignored -> Outcome.UNAVAILABLE;
                    case ProductVariantEvidence.Invalid ignored -> Outcome.INVALID;
                    default -> Outcome.DENIED;
                };
            }
            if (!(association instanceof ObserveInventoryProductAssociation.Confirmed confirmed)) return Outcome.INVALID;
            if (action == Action.INITIALIZE && confirmed.product().lifecycle() == ProductVariantEvidence.Lifecycle.ARCHIVED) {
                return Outcome.DENIED;
            }
            var location = locations.observe(resource.location());
            if (location == null || !resource.location().equals(location.location()) || location.status() == null) {
                return Outcome.INVALID;
            }
            if (location.status() == LocationStatus.UNAVAILABLE) return Outcome.UNAVAILABLE;
            if (location.status() != LocationStatus.ELIGIBLE) return Outcome.DENIED;
            if (!location.matches(resource.location())) return Outcome.INVALID;
            var context = new Context(action, intent, confirmed.product(), location);
            var decision = authority.authorize(context);
            if (decision instanceof Unavailable) return Outcome.UNAVAILABLE;
            if (decision instanceof Denied) return Outcome.DENIED;
            if (!(decision instanceof Authorized allowed) || !allowed.permits(context)) return Outcome.INVALID;
            grant = allowed;
        } catch (DataAccessException | TransactionException failure) {
            return Outcome.UNAVAILABLE;
        } catch (IllegalStateException inconsistent) {
            return Outcome.INVALID;
        }
        if (action == Action.RECONCILE) {
            try {
                return Objects.requireNonNull(reads.execute(status -> store.findOperation(intent.operation())
                        .map(found -> intent.equals(found) ? Outcome.COMMITTED : Outcome.CONFLICT)
                        .orElse(Outcome.ABSENT)));
            } catch (DataAccessException | TransactionException unavailable) {
                return Outcome.UNAVAILABLE;
            } catch (IllegalArgumentException | IllegalStateException inconsistent) {
                return Outcome.INVALID;
            }
        }
        try {
            return Objects.requireNonNull(writes.execute(status -> {
                if (store.insert(grant)) return Outcome.COMMITTED;
                return store.findOperation(intent.operation()).filter(intent::equals).isPresent()
                        ? Outcome.REPLAYED : Outcome.CONFLICT;
            }));
        } catch (DataAccessException | TransactionException uncertain) {
            return Outcome.UNRESOLVED;
        }
    }
}
