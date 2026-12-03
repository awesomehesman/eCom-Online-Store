package com.enterprise.fashion.ecommerce.inventory.application.api;

import java.util.Objects;
import java.util.UUID;

@FunctionalInterface
public interface ControlledInventoryCommitment {
    enum Action { CONVERT, OBSERVE, RELEASE }
    enum Outcome { OUTSTANDING, RELEASED, ABSENT, CONFLICT, EXPIRED, DENIED, UNAVAILABLE }

    record Binding(UUID conversionOperation, ControlledReservationRecovery.Binding original,
            UUID order, UUID orderItem) {
        public Binding {
            Objects.requireNonNull(conversionOperation);
            Objects.requireNonNull(original);
            Objects.requireNonNull(order);
            Objects.requireNonNull(orderItem);
            if (conversionOperation.equals(original.creationOperation())) {
                throw new IllegalArgumentException("Conversion must have an independent operation identity");
            }
        }
    }

    record Request(Action action, Binding binding, UUID releaseOperation) {
        public Request {
            Objects.requireNonNull(action);
            Objects.requireNonNull(binding);
            if ((action == Action.RELEASE) != (releaseOperation != null)
                    || releaseOperation != null && (releaseOperation.equals(binding.conversionOperation())
                            || releaseOperation.equals(binding.original().creationOperation()))) {
                throw new IllegalArgumentException("Invalid commitment release operation");
            }
        }
    }

    Outcome execute(Request request);
}
