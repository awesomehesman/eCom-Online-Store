package com.enterprise.fashion.ecommerce.inventory.application.usecase;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.InventoryCommitmentStore;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Intent;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class ManageInventoryCommitments implements ControlledInventoryCommitment {
    @FunctionalInterface
    public interface Authority {
        Grant authorize(Request request);
    }

    public record Grant(Request request, UUID actor, String reference) {
        boolean permits(Request expected) {
            return expected.equals(request) && actor != null && reference != null
                    && reference.matches("[A-Za-z0-9._:-]{1,128}");
        }
    }

    private final InventoryCommitmentStore store;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final Authority authority;

    public ManageInventoryCommitments(InventoryCommitmentStore store, TransactionOperations transactions,
            Clock clock, Authority authority) {
        this.store = Objects.requireNonNull(store);
        this.transactions = Objects.requireNonNull(transactions);
        this.clock = Objects.requireNonNull(clock);
        this.authority = Objects.requireNonNull(authority);
    }

    @Override
    public Outcome execute(Request request) {
        Objects.requireNonNull(request);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Commitment requires its own Inventory transaction");
        }
        var grant = authority.authorize(request);
        if (grant == null || !grant.permits(request)) return Outcome.DENIED;
        try {
            return Objects.requireNonNull(transactions.execute(status -> executeLocked(request, grant)));
        } catch (DataAccessException | TransactionException failure) {
            return Outcome.UNAVAILABLE;
        }
    }

    private Outcome executeLocked(Request request, Grant grant) {
        var binding = request.binding();
        var original = binding.original();
        var resource = new Resource(new InventoryResourceReference(original.productId(), original.variantId()),
                original.location());
        var stock = store.lockStock(resource).orElse(null);
        if (stock == null || !stock.resource().equals(resource)) return Outcome.CONFLICT;
        var creation = store.operation(original.creationOperation()).orElse(null);
        if (creation == null) return store.reservation(original.reservation()).isEmpty() ? Outcome.ABSENT : Outcome.CONFLICT;
        var intent = new Intent(original.creationOperation(),
                com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Action.RESERVE,
                original.reservation(), resource, original.checkoutLine(), original.quantity(), original.creationCorrelation());
        if (!intent.equals(creation.intent())) return Outcome.CONFLICT;

        var committed = store.commitment(binding.conversionOperation()).orElse(null);
        if (committed != null && !committed.binding().equals(binding)) return Outcome.CONFLICT;
        if (committed != null && committed.releaseOperation() != null) {
            return request.action() == Action.RELEASE && !committed.releaseOperation().equals(request.releaseOperation())
                    ? Outcome.CONFLICT : Outcome.RELEASED;
        }
        if (request.action() == Action.OBSERVE || committed != null && request.action() == Action.CONVERT) {
            return committed == null ? Outcome.ABSENT : Outcome.OUTSTANDING;
        }
        if (request.action() == Action.RELEASE && committed == null) return Outcome.ABSENT;

        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (request.action() == Action.CONVERT) {
            var stored = store.reservation(original.reservation()).orElse(null);
            if (stored == null || !stored.creationOperation().equals(original.creationOperation())
                    || stored.released() || stored.converted() || now.isBefore(stored.reservation().createdAt())) return Outcome.CONFLICT;
            if (!now.isBefore(creation.expiresAt())) return Outcome.EXPIRED;
        } else if (now.isBefore(committed.recordedAt())) {
            return Outcome.UNAVAILABLE;
        }
        if (!store.observeTime(resource, now)) return Outcome.UNAVAILABLE;
        if (request.action() == Action.RELEASE) {
            return store.appendCommitmentRelease(request.releaseOperation(), binding.conversionOperation(), now,
                    grant.actor(), grant.reference()) ? Outcome.RELEASED : Outcome.CONFLICT;
        }
        return store.appendCommitment(binding, now, grant.actor(), grant.reference())
                ? Outcome.OUTSTANDING : Outcome.CONFLICT;
    }
}
