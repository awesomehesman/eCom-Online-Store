package com.enterprise.fashion.ecommerce.order.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Authoritative Order record with immutable purchase snapshot. Follows 05-D03:
 * "Durable purchase authority precedes Payment execution. Validated Payment success
 * precedes Order creation. Exact Order-bound Inventory commitment and independent
 * Order-owned confirmation evidence precede confirmation."
 */
public record Order(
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
        String failureReason,
        List<OrderLine> lines
) {
    public enum Status {
        CREATED,
        PAYMENT_PENDING,
        PAYMENT_CONFIRMED,
        COMMITTED,
        CONFIRMED,
        FAILED
    }

    public Order {
        Objects.requireNonNull(orderId, "Order ID required");
        Objects.requireNonNull(ownerId, "Owner ID required");
        Objects.requireNonNull(checkoutId, "Checkout ID required");
        Objects.requireNonNull(cartId, "Cart ID required");
        Objects.requireNonNull(commercialQuoteId, "Commercial quote ID required");
        Objects.requireNonNull(status, "Status required");
        Objects.requireNonNull(totalAmount, "Total amount required");
        Objects.requireNonNull(currency, "Currency required");
        Objects.requireNonNull(createdAt, "Created timestamp required");
        Objects.requireNonNull(lines, "Order lines required");

        if (cartRevision < 0) {
            throw new IllegalArgumentException("Invalid cart revision");
        }
        if (totalAmount.signum() <= 0) {
            throw new IllegalArgumentException("Total amount must be positive");
        }
        if (!"ZAR".equals(currency)) {
            throw new IllegalArgumentException("Only ZAR currency supported");
        }
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("Order must have at least one line");
        }
        if (status == Status.CONFIRMED && confirmedAt == null) {
            throw new IllegalArgumentException("Confirmed Order requires confirmation timestamp");
        }
        if (status == Status.FAILED && failureReason == null) {
            throw new IllegalArgumentException("Failed Order requires failure reason");
        }

        lines = List.copyOf(lines);

        // Verify total matches line sum
        BigDecimal lineTotal = lines.stream()
                .map(OrderLine::lineAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (totalAmount.compareTo(lineTotal) != 0) {
            throw new IllegalArgumentException("Total amount must equal sum of line amounts");
        }
    }

    public boolean isTerminal() {
        return status == Status.CONFIRMED || status == Status.FAILED;
    }

    public Order withStatus(Status newStatus) {
        return new Order(orderId, ownerId, checkoutId, cartId, cartRevision, commercialQuoteId,
                paymentId, newStatus, totalAmount, currency, createdAt, confirmedAt, failureReason, lines);
    }

    public Order withPaymentId(UUID newPaymentId) {
        return new Order(orderId, ownerId, checkoutId, cartId, cartRevision, commercialQuoteId,
                newPaymentId, status, totalAmount, currency, createdAt, confirmedAt, failureReason, lines);
    }

    public Order withConfirmation(Instant timestamp) {
        return new Order(orderId, ownerId, checkoutId, cartId, cartRevision, commercialQuoteId,
                paymentId, Status.CONFIRMED, totalAmount, currency, createdAt, timestamp, failureReason, lines);
    }

    public Order withFailure(String reason) {
        return new Order(orderId, ownerId, checkoutId, cartId, cartRevision, commercialQuoteId,
                paymentId, Status.FAILED, totalAmount, currency, createdAt, confirmedAt, reason, lines);
    }

    public Order withCommittedLine(int lineNumber, UUID commitmentOperationId) {
        var updatedLines = lines.stream()
                .map(line -> line.lineNumber() == lineNumber
                        ? line.withCommitment(commitmentOperationId)
                        : line)
                .toList();
        return new Order(orderId, ownerId, checkoutId, cartId, cartRevision, commercialQuoteId,
                paymentId, status, totalAmount, currency, createdAt, confirmedAt, failureReason, updatedLines);
    }
}
