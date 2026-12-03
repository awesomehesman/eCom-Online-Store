package com.enterprise.fashion.ecommerce.inventory.application.usecase;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Intent;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationRecoveryAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationRecoveryStore;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Orders exact recovery against allocation on the immutable Inventory Stock row. */
public final class RecoverStockReservation implements ControlledReservationRecovery {
    private final ReservationRecoveryAuthority authority;
    private final ReservationRecoveryStore store;
    private final Clock clock;
    private final TransactionOperations ordering;

    public RecoverStockReservation(ReservationRecoveryAuthority authority, ReservationRecoveryStore store,
            Clock clock, TransactionOperations ordering) {
        this.authority = Objects.requireNonNull(authority);
        this.store = Objects.requireNonNull(store);
        this.clock = Objects.requireNonNull(clock);
        this.ordering = Objects.requireNonNull(ordering);
    }

    @Override
    public Result execute(Request request) {
        Objects.requireNonNull(request);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Inventory recovery requires its own transaction");
        }
        try {
            var grant = authority.authorize(request);
            if (grant == null || !grant.permits(request)) return status(State.DENIED);
            return Objects.requireNonNull(ordering.execute(transaction -> recover(request, grant)));
        } catch (DataAccessException | TransactionException failure) {
            return status(request.action() == Action.RELEASE ? State.UNRESOLVED : State.UNAVAILABLE);
        } catch (IllegalArgumentException | IllegalStateException | java.time.DateTimeException failure) {
            return status(State.UNAVAILABLE);
        }
    }

    private Result recover(Request request, ReservationRecoveryAuthority.Grant grant) {
        var binding = request.binding();
        var resource = new Resource(new InventoryResourceReference(binding.productId(), binding.variantId()),
                binding.location());
        var stock = store.lockStock(resource).orElse(null);
        if (stock != null && !stock.resource().equals(resource)) return status(State.CONFLICT);
        var creation = store.operation(binding.creationOperation()).orElse(null);
        if (creation == null) {
            return status(store.reservation(binding.reservation()).isPresent() ? State.CONFLICT : State.ABSENT);
        }
        var expected = new Intent(binding.creationOperation(),
                com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Action.RESERVE,
                binding.reservation(), resource, binding.checkoutLine(), binding.quantity(), binding.creationCorrelation());
        if (!expected.equals(creation.intent())) return status(State.CONFLICT);
        if (stock == null) return status(State.UNAVAILABLE);
        var stored = store.reservation(binding.reservation()).orElse(null);
        if (stored == null || !binding.creationOperation().equals(stored.creationOperation())
                || !creation.expiresAt().equals(stored.reservation().expiresAt())
                || !resource.equals(stored.reservation().resource())
                || !binding.checkoutLine().equals(stored.reservation().checkout())
                || binding.quantity() != stored.reservation().quantity()) return status(State.UNAVAILABLE);
        if (request.action() == Action.RECONCILE_RESERVE) return status(State.COMMITTED);
        if (stored.converted()) return status(State.CONFLICT);

        Intent release = null;
        if (request.releaseOperation() != null) {
            release = new Intent(request.releaseOperation(),
                    com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Action.RELEASE,
                    binding.reservation(), resource, binding.checkoutLine(), binding.quantity(), request.releaseCorrelation());
            var existing = store.operation(release.operation()).orElse(null);
            if (existing != null) return status(release.equals(existing.intent())
                    && creation.expiresAt().equals(existing.expiresAt()) ? State.COMMITTED : State.CONFLICT);
            if (request.action() == Action.RECONCILE_RELEASE) return status(State.ABSENT);
        }
        if (stored.released()) return status(State.RELEASED);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (now.isBefore(stored.reservation().createdAt())
                || now.isAfter(Instant.parse("9999-12-31T23:59:59.999999Z"))
                || !store.observeTime(resource, now)) return status(State.UNAVAILABLE);
        if (!now.isBefore(creation.expiresAt())) return status(State.EXPIRED);
        if (release == null) return new Result(State.ACTIVE, creation.expiresAt());
        return status(store.appendRecoveredRelease(release, grant, now, creation.expiresAt(), binding.creationOperation())
                ? State.COMMITTED : State.CONFLICT);
    }

    private static Result status(State state) { return new Result(state, null); }
}
