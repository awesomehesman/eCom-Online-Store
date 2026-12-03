package com.enterprise.fashion.ecommerce.payment.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Payment attempt with provider-neutral architecture. Follows 05-D04:
 * "An isolated server-side deterministic synthetic adapter may exercise correlated,
 * durable Payment effects and success, decline, failure, pending, uncertainty,
 * duplicate and contradictory outcomes."
 */
public record Payment(
        UUID paymentId,
        UUID operationId,
        UUID ownerId,
        UUID checkoutId,
        UUID orderId,
        String providerId,
        BigDecimal amount,
        String currency,
        Status status,
        Instant createdAt,
        Instant resolvedAt,
        String providerReference,
        String failureCode,
        String failureMessage
) {
    public enum Status {
        INITIATED,
        PENDING,
        CONFIRMED,
        DECLINED,
        FAILED,
        UNCERTAIN,
        DUPLICATE
    }

    public Payment {
        Objects.requireNonNull(paymentId, "Payment ID required");
        Objects.requireNonNull(operationId, "Operation ID required");
        Objects.requireNonNull(ownerId, "Owner ID required");
        Objects.requireNonNull(checkoutId, "Checkout ID required");
        Objects.requireNonNull(providerId, "Provider ID required");
        Objects.requireNonNull(amount, "Amount required");
        Objects.requireNonNull(currency, "Currency required");
        Objects.requireNonNull(status, "Status required");
        Objects.requireNonNull(createdAt, "Created timestamp required");

        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be positive");
        }
        if (amount.scale() > 2) {
            throw new IllegalArgumentException("Amount precision exceeds two decimal places");
        }
        if (!"ZAR".equals(currency)) {
            throw new IllegalArgumentException("Only ZAR currency supported");
        }
        if (isTerminal() && resolvedAt == null) {
            throw new IllegalArgumentException("Terminal status requires resolved timestamp");
        }
        if ((status == Status.DECLINED || status == Status.FAILED) && failureCode == null) {
            throw new IllegalArgumentException("Decline/failure requires failure code");
        }
    }

    public boolean isTerminal() {
        return status == Status.CONFIRMED || status == Status.DECLINED || status == Status.FAILED;
    }

    public boolean isSuccessful() {
        return status == Status.CONFIRMED;
    }

    public Payment withStatus(Status newStatus, Instant resolution) {
        return new Payment(paymentId, operationId, ownerId, checkoutId, orderId, providerId,
                amount, currency, newStatus, createdAt, resolution, providerReference, failureCode, failureMessage);
    }

    public Payment withOrderId(UUID newOrderId) {
        return new Payment(paymentId, operationId, ownerId, checkoutId, newOrderId, providerId,
                amount, currency, status, createdAt, resolvedAt, providerReference, failureCode, failureMessage);
    }

    public Payment withProviderReference(String reference) {
        return new Payment(paymentId, operationId, ownerId, checkoutId, orderId, providerId,
                amount, currency, status, createdAt, resolvedAt, reference, failureCode, failureMessage);
    }

    public Payment withDecline(String code, String message, Instant resolution) {
        return new Payment(paymentId, operationId, ownerId, checkoutId, orderId, providerId,
                amount, currency, Status.DECLINED, createdAt, resolution, providerReference, code, message);
    }

    public Payment withFailure(String code, String message, Instant resolution) {
        return new Payment(paymentId, operationId, ownerId, checkoutId, orderId, providerId,
                amount, currency, Status.FAILED, createdAt, resolution, providerReference, code, message);
    }

    public Payment withConfirmation(Instant resolution, String reference) {
        return new Payment(paymentId, operationId, ownerId, checkoutId, orderId, providerId,
                amount, currency, Status.CONFIRMED, createdAt, resolution, reference, failureCode, failureMessage);
    }
}
