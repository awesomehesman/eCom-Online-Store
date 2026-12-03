package com.enterprise.fashion.ecommerce.order.domain.model;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable Order line with exact commercial evidence binding. Preserves the
 * acknowledged price, quantity, and product evidence at time of purchase.
 */
public record OrderLine(
        int lineNumber,
        String productReference,
        String variantReference,
        int quantity,
        BigDecimal unitPrice,
        BigDecimal lineAmount,
        String productEvidence,
        String priceEvidence,
        UUID reservationId,
        UUID commitmentOperationId
) {
    private static final String REFERENCE_PATTERN = "^[A-Za-z0-9_-]{1,128}$";

    public OrderLine {
        if (lineNumber < 1) {
            throw new IllegalArgumentException("Line number must be positive");
        }
        Objects.requireNonNull(productReference, "Product reference required");
        Objects.requireNonNull(variantReference, "Variant reference required");
        if (!productReference.matches(REFERENCE_PATTERN)) {
            throw new IllegalArgumentException("Invalid product reference format");
        }
        if (!variantReference.matches(REFERENCE_PATTERN)) {
            throw new IllegalArgumentException("Invalid variant reference format");
        }
        if (quantity < 1) {
            throw new IllegalArgumentException("Quantity must be positive");
        }
        Objects.requireNonNull(unitPrice, "Unit price required");
        Objects.requireNonNull(lineAmount, "Line amount required");
        if (unitPrice.signum() <= 0 || unitPrice.scale() != 2 || unitPrice.precision() > 12) {
            throw new IllegalArgumentException("Unit price must be positive");
        }
        if (lineAmount.signum() <= 0 || lineAmount.scale() != 2 || lineAmount.precision() > 12) {
            throw new IllegalArgumentException("Line amount must be positive");
        }
        Objects.requireNonNull(productEvidence, "Product evidence required");
        Objects.requireNonNull(priceEvidence, "Price evidence required");
        Objects.requireNonNull(reservationId, "Reservation ID required");

        // Verify exact calculation
        BigDecimal expectedAmount = unitPrice.multiply(BigDecimal.valueOf(quantity));
        if (lineAmount.compareTo(expectedAmount) != 0) {
            throw new IllegalArgumentException("Line amount must equal unit price times quantity");
        }
    }

    public OrderLine withCommitment(UUID operationId) {
        return new OrderLine(lineNumber, productReference, variantReference, quantity,
                unitPrice, lineAmount, productEvidence, priceEvidence, reservationId, operationId);
    }

    public boolean isCommitted() {
        return commitmentOperationId != null;
    }
}
