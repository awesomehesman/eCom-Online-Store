package com.enterprise.fashion.ecommerce.inventory.application.api;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Inventory-owned boundary for exact existing-hold recovery. No allocation operation is exposed. */
@FunctionalInterface
public interface ControlledReservationRecovery {
    enum Action { OBSERVE, RECONCILE_RESERVE, RECONCILE_RELEASE, RELEASE }
    enum State { ACTIVE, EXPIRED, RELEASED, COMMITTED, ABSENT, CONFLICT, DENIED, UNAVAILABLE, UNRESOLVED }

    record Binding(UUID creationOperation, UUID reservation, String productId, String variantId, String location,
            String checkoutLine, long quantity, String creationCorrelation) {
        public Binding {
            Objects.requireNonNull(creationOperation);
            Objects.requireNonNull(reservation);
            for (String field : new String[] {productId, variantId, location, checkoutLine, creationCorrelation}) {
                if (field == null || !field.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}")) {
                    throw new IllegalArgumentException("Invalid reservation binding");
                }
            }
            if (quantity < 1) throw new IllegalArgumentException("Invalid reservation quantity");
        }
    }

    record Request(Action action, Binding binding, UUID releaseOperation, String releaseCorrelation) {
        public Request {
            Objects.requireNonNull(action);
            Objects.requireNonNull(binding);
            if (action == Action.RELEASE || action == Action.RECONCILE_RELEASE) {
                if (releaseOperation == null || releaseOperation.equals(binding.creationOperation())
                        || releaseCorrelation == null || !releaseCorrelation.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}")) {
                    throw new IllegalArgumentException("Invalid release identity");
                }
            } else if (releaseOperation != null || releaseCorrelation != null) {
                throw new IllegalArgumentException("Unexpected release identity");
            }
        }
    }

    record Result(State state, Instant expiresAt) {
        public Result {
            Objects.requireNonNull(state);
            if ((state == State.ACTIVE) != (expiresAt != null)) throw new IllegalArgumentException("Invalid hold result");
        }
    }

    Result execute(Request request);
}
