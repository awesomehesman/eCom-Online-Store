package com.enterprise.fashion.ecommerce.inventory.application.usecase;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledAvailabilityObservation;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledAvailabilityObservation.State;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.*;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPolicyPort;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPolicyPort.Policy;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Locations;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.LocationEvidence;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.LocationStatus;
import com.enterprise.fashion.ecommerce.inventory.application.query.ObserveInventoryProductAssociation;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import com.enterprise.fashion.ecommerce.inventory.domain.model.StockReservation;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Isolated owner-local allocation. No production composition or default policy is provided. */
public final class ManageStockReservations {
    public enum Mutation {
        COMMITTED, REPLAYED, ABSENT, CONFLICT, INSUFFICIENT, EXPIRED, RELEASED,
        DENIED, INVALID, UNAVAILABLE, UNRESOLVED
    }

    public enum Availability {
        POSITIVE, ZERO, NO_STOCK, PRODUCT_ABSENT, VARIANT_NOT_ASSOCIATED, PRODUCT_INELIGIBLE,
        LOCATION_INELIGIBLE, UNKNOWN_OBLIGATIONS, INCONSISTENT, UNAVAILABLE
    }

    public record AvailableStock(Availability status, Long quantity) {
        public AvailableStock {
            Objects.requireNonNull(status);
            if ((status == Availability.POSITIVE || status == Availability.ZERO) != (quantity != null)
                    || (quantity != null && (quantity < 0 || (quantity == 0) != (status == Availability.ZERO)))) {
                throw new IllegalArgumentException("Invalid availability result");
            }
        }
    }

    private final ObserveInventoryProductAssociation products;
    private final Locations locations;
    private final ReservationPolicyPort policies;
    private final ReservationAuthority authority;
    private final ReservationPersistencePort store;
    private final Clock clock;
    private final TransactionOperations ordering;

    public ManageStockReservations(ObserveInventoryProductAssociation products, Locations locations,
            ReservationPolicyPort policies, ReservationAuthority authority, ReservationPersistencePort store,
            Clock clock, TransactionOperations ordering) {
        this.products = Objects.requireNonNull(products);
        this.locations = Objects.requireNonNull(locations);
        this.policies = Objects.requireNonNull(policies);
        this.authority = Objects.requireNonNull(authority);
        this.store = Objects.requireNonNull(store);
        this.clock = Objects.requireNonNull(clock);
        this.ordering = Objects.requireNonNull(ordering);
    }

    public Mutation execute(Intent intent) {
        requireBoundary();
        if (intent == null) return Mutation.INVALID;
        Grant grant;
        try {
            grant = authorize(intent, Use.MUTATE);
        } catch (Rejected failure) {
            return failure.outcome;
        } catch (DataAccessException | TransactionException unavailable) {
            return Mutation.UNAVAILABLE;
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException | DateTimeException invalid) {
            return Mutation.INVALID;
        }
        try {
            return Objects.requireNonNull(ordering.execute(status -> mutate(grant)));
        } catch (DataAccessException | TransactionException uncertain) {
            return Mutation.UNRESOLVED;
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException | DateTimeException invalid) {
            return Mutation.INVALID;
        }
    }

    public Mutation reconcile(Intent intent) {
        requireBoundary();
        if (intent == null) return Mutation.INVALID;
        try {
            authorize(intent, Use.RECONCILE);
            return Objects.requireNonNull(ordering.execute(status -> {
                var stock = store.lockStock(intent.resource());
                if (stock.isPresent() && !stock.orElseThrow().resource().equals(intent.resource())) {
                    return Mutation.CONFLICT;
                }
                return store.operation(intent.operation())
                        .map(found -> found.intent().equals(intent) ? Mutation.COMMITTED : Mutation.CONFLICT)
                        .orElse(Mutation.ABSENT);
            }));
        } catch (Rejected failure) {
            return failure.outcome;
        } catch (DataAccessException | TransactionException unavailable) {
            return Mutation.UNAVAILABLE;
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return Mutation.INVALID;
        }
    }

    public ControlledAvailabilityObservation controlledObservation(String qualifiedLocation) {
        Objects.requireNonNull(qualifiedLocation);
        return (product, variant) -> switch (available(
                new Resource(new InventoryResourceReference(product, variant), qualifiedLocation)).status()) {
            case POSITIVE -> State.POSITIVE;
            case ZERO -> State.ZERO;
            case UNAVAILABLE, INCONSISTENT -> State.UNAVAILABLE;
            default -> State.NOT_ESTABLISHED;
        };
    }

    public AvailableStock available(Resource resource) {
        requireBoundary();
        if (resource == null) return unavailable(Availability.INCONSISTENT);
        try {
            var context = evidence(resource, false);
            if (context.failure() != null) return unavailable(context.failure());
            return Objects.requireNonNull(ordering.execute(status -> {
                var stock = store.lockStock(resource).orElse(null);
                if (stock == null) return unavailable(Availability.NO_STOCK);
                if (!resource.equals(stock.resource())) return unavailable(Availability.INCONSISTENT);
                Instant now = time();
                if (!store.observeTime(resource, now)) return unavailable(Availability.UNAVAILABLE);
                long remaining = StockReservation.available(stock.quantity(), store.activeQuantities(resource, now));
                return new AvailableStock(remaining == 0 ? Availability.ZERO : Availability.POSITIVE, remaining);
            }));
        } catch (DataAccessException | TransactionException unavailable) {
            return unavailable(Availability.UNAVAILABLE);
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException | DateTimeException inconsistent) {
            return unavailable(Availability.INCONSISTENT);
        }
    }

    private Mutation mutate(Grant grant) {
        Intent intent = grant.context().intent();
        Resource resource = intent.resource();
        var stock = store.lockStock(resource).orElse(null);
        if (stock == null) return Mutation.ABSENT;
        if (!resource.equals(stock.resource())) return Mutation.CONFLICT;
        var previous = store.operation(intent.operation());
        if (previous.isPresent()) {
            return previous.orElseThrow().intent().equals(intent) ? Mutation.REPLAYED : Mutation.CONFLICT;
        }
        Instant now = time();
        if (!store.observeTime(resource, now)) return Mutation.UNAVAILABLE;
        var existing = store.reservation(intent.reservation()).orElse(null);
        if (intent.action() == Action.RESERVE) {
            if (existing != null) return Mutation.CONFLICT;
            Instant deadline = StockReservation.deadline(now, grant.context().policy().duration());
            long remaining = StockReservation.available(stock.quantity(), store.activeQuantities(resource, now));
            if (intent.quantity() > remaining) return Mutation.INSUFFICIENT;
            return store.append(grant, now, deadline, null) ? Mutation.COMMITTED : Mutation.CONFLICT;
        }
        if (existing == null) return Mutation.ABSENT;
        if (existing.converted()) return Mutation.CONFLICT;
        var reservation = existing.reservation();
        if (!resource.equals(reservation.resource()) || !intent.checkout().equals(reservation.checkout())
                || intent.quantity() != reservation.quantity()) return Mutation.CONFLICT;
        return switch (reservation.stateAt(now, existing.released())) {
            case EXPIRED -> Mutation.EXPIRED;
            case RELEASED -> Mutation.RELEASED;
            case ACTIVE -> store.append(grant, now, reservation.expiresAt(), existing.creationOperation())
                    ? Mutation.COMMITTED : Mutation.CONFLICT;
        };
    }

    private Grant authorize(Intent intent, Use use) {
        var facts = evidence(intent.resource(), use == Use.RECONCILE || intent.action() == Action.RELEASE);
        if (facts.failure() != null) {
            throw new Rejected(switch (facts.failure()) {
                case UNAVAILABLE, UNKNOWN_OBLIGATIONS -> Mutation.UNAVAILABLE;
                case INCONSISTENT -> Mutation.INVALID;
                default -> Mutation.DENIED;
            });
        }
        if (use == Use.MUTATE && intent.action() == Action.RESERVE) {
            // Validate evidence before authorization and storage. The actual deadline is
            // computed from a later trusted sample under the Stock lock.
            StockReservation.deadline(Instant.EPOCH, facts.policy().duration());
        }
        var context = new Context(use, intent, facts.product(), facts.location(), facts.policy());
        var answer = authority.authorize(context);
        if (answer instanceof Denied) throw new Rejected(Mutation.DENIED);
        if (answer instanceof Unavailable) throw new Rejected(Mutation.UNAVAILABLE);
        if (!(answer instanceof Grant grant) || !grant.permits(context)) throw new Rejected(Mutation.INVALID);
        return grant;
    }

    private Evidence evidence(Resource resource, boolean allowArchived) {
        var association = products.observe(resource.association());
        if (association instanceof ObserveInventoryProductAssociation.NotConfirmed failure) {
            return Evidence.failure(switch (failure.product()) {
                case ProductVariantEvidence.ProductAbsent ignored -> Availability.PRODUCT_ABSENT;
                case ProductVariantEvidence.VariantNotAssociated ignored -> Availability.VARIANT_NOT_ASSOCIATED;
                case ProductVariantEvidence.Unavailable ignored -> Availability.UNAVAILABLE;
                default -> Availability.INCONSISTENT;
            });
        }
        if (!(association instanceof ObserveInventoryProductAssociation.Confirmed exact)) {
            return Evidence.failure(Availability.INCONSISTENT);
        }
        if (!allowArchived && exact.product().lifecycle() == ProductVariantEvidence.Lifecycle.ARCHIVED) {
            return Evidence.failure(Availability.PRODUCT_INELIGIBLE);
        }
        var location = locations.observe(resource.location());
        if (location == null || location.status() == LocationStatus.UNAVAILABLE) {
            return Evidence.failure(Availability.UNAVAILABLE);
        }
        if (!resource.location().equals(location.location()) || location.status() == null) {
            return Evidence.failure(Availability.INCONSISTENT);
        }
        if (location.status() != LocationStatus.ELIGIBLE) return Evidence.failure(Availability.LOCATION_INELIGIBLE);
        if (!location.matches(resource.location())) return Evidence.failure(Availability.INCONSISTENT);
        var policy = policies.current(resource);
        if (policy == null) return Evidence.failure(Availability.UNAVAILABLE);
        if (!resource.location().equals(policy.location()) || !StockReservation.safeReference(policy.reference())) {
            return Evidence.failure(Availability.INCONSISTENT);
        }
        if (policy.scope() != ReservationPolicyPort.Scope.FIXED_STOCK_RESERVATIONS_ONLY) {
            return Evidence.failure(Availability.UNKNOWN_OBLIGATIONS);
        }
        return new Evidence(exact.product(), location, policy, null);
    }

    private Instant time() {
        Instant sample = clock.instant();
        if (sample == null) throw new DateTimeException("Trusted time unavailable");
        Instant now = sample.truncatedTo(ChronoUnit.MICROS);
        if (now.isBefore(Instant.EPOCH) || now.isAfter(Instant.parse("9999-12-31T23:59:59.999999Z"))) {
            throw new IllegalArgumentException("Trusted time outside supported range");
        }
        return now;
    }

    private static void requireBoundary() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Reservation operations must own the Inventory transaction");
        }
    }

    private static AvailableStock unavailable(Availability status) { return new AvailableStock(status, null); }

    private record Evidence(ConfirmedAssociation product, LocationEvidence location, Policy policy, Availability failure) {
        private static Evidence failure(Availability status) { return new Evidence(null, null, null, status); }
    }

    private static final class Rejected extends RuntimeException {
        private final Mutation outcome;
        private Rejected(Mutation outcome) { this.outcome = outcome; }
    }
}
