package com.enterprise.fashion.ecommerce.checkout.application.port.out;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Port for observing Checkout state without direct dependency on Checkout internals.
 * Used by PurchaseOrchestration to verify checkout readiness before Payment.
 */
public interface CheckoutObservationPort {

    /**
     * Observes the current state of a checkout attempt.
     */
    Optional<CheckoutState> observe(UUID checkoutId, UUID ownerId, UUID cartId);

    /**
     * Checkout state observation.
     */
    record CheckoutState(
            UUID checkoutId,
            UUID ownerId,
            UUID cartId,
            long cartRevision,
            UUID quoteId,
            Status status,
            List<LineEvidence> lines
    ) {}

    enum Status {
        INITIATED,
        ACKNOWLEDGEMENT_REQUIRED,
        RESERVING,
        READY,
        RECOVERY_REQUIRED,
        CANCELLED,
        INVALIDATED
    }

    /**
     * Immutable line evidence binding.
     */
    record LineEvidence(
            String productReference,
            String variantReference,
            int quantity,
            BigDecimal amount,
            String productEvidence,
            String priceEvidence,
            UUID reservationId
    ) {}
}
