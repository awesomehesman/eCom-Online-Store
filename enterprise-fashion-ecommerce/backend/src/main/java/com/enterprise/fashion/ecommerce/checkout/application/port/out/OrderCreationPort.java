package com.enterprise.fashion.ecommerce.checkout.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Port for creating Orders within purchase orchestration.
 * Returns purchase-local evidence types to avoid cross-module domain dependencies.
 */
public interface OrderCreationPort {

    /**
     * Creates an Order from purchase intent.
     */
    CreationResult create(CreationIntent intent);

    /**
     * Updates Order status after Payment confirmation.
     */
    void updateWithPayment(UUID orderId, UUID paymentId, Status newStatus);

    /**
     * Commits Order inventory and confirms the Order.
     * Returns the confirmed order evidence.
     */
    OrderEvidence confirmWithInventory(UUID orderId, Instant confirmedAt);

    record CreationIntent(
            UUID operationId,
            UUID ownerId,
            UUID checkoutId,
            UUID cartId,
            long cartRevision,
            UUID commercialQuoteId,
            List<LineIntent> lines
    ) {
        public CreationIntent {
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(ownerId);
            Objects.requireNonNull(checkoutId);
            Objects.requireNonNull(cartId);
            Objects.requireNonNull(commercialQuoteId);
            Objects.requireNonNull(lines);
            if (lines.isEmpty()) {
                throw new IllegalArgumentException("At least one line required");
            }
            lines = List.copyOf(lines);
        }
    }

    record LineIntent(
            String productReference,
            String variantReference,
            int quantity,
            BigDecimal unitPrice,
            String productEvidence,
            String priceEvidence,
            UUID reservationId
    ) {
        public LineIntent {
            Objects.requireNonNull(productReference);
            Objects.requireNonNull(variantReference);
            Objects.requireNonNull(unitPrice);
            Objects.requireNonNull(productEvidence);
            Objects.requireNonNull(priceEvidence);
            Objects.requireNonNull(reservationId);
        }
    }

    record CreationResult(
            Outcome outcome,
            OrderEvidence evidence
    ) {
        public CreationResult {
            Objects.requireNonNull(outcome);
        }
    }

    enum Outcome {
        CREATED, REPLAYED, CONFLICT, EVIDENCE_MISMATCH, UNAVAILABLE, INVALID
    }

    /**
     * Purchase-local Order evidence for orchestration decisions.
     * Contains only what orchestration needs - no domain internals.
     */
    record OrderEvidence(
            UUID orderId,
            UUID ownerId,
            UUID checkoutId,
            UUID cartId,
            long cartRevision,
            UUID commercialQuoteId,
            UUID paymentId,
            Status status,
            BigDecimal totalAmount,
            String currency,
            Instant createdAt,
            Instant confirmedAt,
            List<LineEvidence> lines
    ) {
        public OrderEvidence {
            Objects.requireNonNull(orderId);
            Objects.requireNonNull(ownerId);
            Objects.requireNonNull(checkoutId);
            Objects.requireNonNull(cartId);
            Objects.requireNonNull(commercialQuoteId);
            Objects.requireNonNull(status);
            Objects.requireNonNull(totalAmount);
            Objects.requireNonNull(currency);
            Objects.requireNonNull(createdAt);
            Objects.requireNonNull(lines);
            lines = List.copyOf(lines);
        }

        public boolean isConfirmed() {
            return status == Status.CONFIRMED;
        }
    }

    record LineEvidence(
            int lineNumber,
            String productReference,
            String variantReference,
            int quantity,
            BigDecimal unitPrice,
            BigDecimal lineAmount,
            UUID reservationId
    ) {}

    enum Status {
        CREATED,
        PAYMENT_PENDING,
        PAYMENT_CONFIRMED,
        COMMITTED,
        CONFIRMED,
        FAILED
    }
}
