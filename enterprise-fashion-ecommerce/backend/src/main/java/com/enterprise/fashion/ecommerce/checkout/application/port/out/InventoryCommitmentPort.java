package com.enterprise.fashion.ecommerce.checkout.application.port.out;

import java.util.Objects;
import java.util.UUID;

/**
 * Port for committing inventory within purchase orchestration.
 * Per 05-D03: "Inventory atomically replaces each active hold with its outstanding
 * commitment without double subtraction or increased availability."
 */
public interface InventoryCommitmentPort {

    /**
     * Commits inventory for an Order, atomically converting holds to commitments.
     */
    CommitResult commit(UUID orderId, CheckoutObservationPort.CheckoutState checkoutState);

    record CommitResult(boolean succeeded, String reason) {
        public static CommitResult success() {
            return new CommitResult(true, null);
        }

        public static CommitResult failure(String reason) {
            Objects.requireNonNull(reason);
            return new CommitResult(false, reason);
        }
    }
}
