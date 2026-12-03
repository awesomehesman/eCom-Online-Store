package com.enterprise.fashion.ecommerce.checkout.application.port.out;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Port for executing Payment within purchase orchestration.
 * Returns purchase-local evidence types to avoid cross-module domain dependencies.
 */
public interface PaymentExecutionPort {

    /**
     * Executes a Payment for a purchase.
     */
    ExecutionResult execute(ExecutionIntent intent);

    ExecutionResult observe(ExecutionIntent intent);

    record ExecutionIntent(
            UUID operationId,
            UUID ownerId,
            UUID checkoutId,
            BigDecimal amount,
            String currency,
            String providerId,
            String correlation
    ) {
        public ExecutionIntent {
            Objects.requireNonNull(operationId, "Operation ID required");
            Objects.requireNonNull(ownerId, "Owner ID required");
            Objects.requireNonNull(checkoutId, "Checkout ID required");
            Objects.requireNonNull(amount, "Amount required");
            Objects.requireNonNull(currency, "Currency required");
            Objects.requireNonNull(providerId, "Provider ID required");
        }
    }

    record ExecutionResult(
            Outcome outcome,
            PaymentEvidence evidence,
            String providerReference,
            String failureCode
    ) {
        public ExecutionResult {
            Objects.requireNonNull(outcome);
        }
    }

    enum Outcome {
        CONFIRMED, DECLINED, FAILED, PENDING, UNCERTAIN,
        REPLAYED, CONFLICT, PROVIDER_UNAVAILABLE, CHECKOUT_CONFLICT, UNAVAILABLE, INVALID
    }

    /**
     * Purchase-local Payment evidence for orchestration decisions.
     * Contains only what orchestration needs - no domain internals.
     */
    record PaymentEvidence(
            UUID paymentId,
            UUID operationId,
            UUID checkoutId,
            BigDecimal amount,
            String currency,
            Status status,
            Instant createdAt,
            Instant resolvedAt,
            String providerReference
    ) {
        public PaymentEvidence {
            Objects.requireNonNull(paymentId);
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(checkoutId);
            Objects.requireNonNull(amount);
            Objects.requireNonNull(currency);
            Objects.requireNonNull(status);
            Objects.requireNonNull(createdAt);
        }

        public boolean isSuccessful() {
            return status == Status.CONFIRMED;
        }

        public boolean isTerminal() {
            return status == Status.CONFIRMED || status == Status.DECLINED || status == Status.FAILED;
        }
    }

    enum Status {
        INITIATED, PENDING, CONFIRMED, DECLINED, FAILED, UNCERTAIN
    }
}
