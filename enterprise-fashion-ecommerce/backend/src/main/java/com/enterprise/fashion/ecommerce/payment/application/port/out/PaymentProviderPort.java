package com.enterprise.fashion.ecommerce.payment.application.port.out;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Provider-neutral Payment execution port. Each provider adapter implements this
 * interface. Per 05-D04: "Persist original operation identities before cross-owner
 * effects. Reconcile before retry."
 */
public interface PaymentProviderPort {

    /**
     * Returns the provider identifier this adapter handles.
     */
    String providerId();

    /**
     * Executes a Payment attempt. Returns the provider's response.
     * The operation must already be persisted for reconciliation.
     */
    ExecutionResult execute(ExecutionRequest request);

    /**
     * Reconciles an uncertain or pending Payment with the provider.
     */
    ReconciliationResult reconcile(UUID paymentId, UUID operationId);

    /**
     * Execution request containing all necessary information.
     */
    record ExecutionRequest(
            UUID paymentId,
            UUID operationId,
            UUID checkoutId,
            BigDecimal amount,
            String currency,
            String correlation
    ) {
        public ExecutionRequest {
            Objects.requireNonNull(paymentId);
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(checkoutId);
            Objects.requireNonNull(amount);
            Objects.requireNonNull(currency);
            if (amount.signum() <= 0) {
                throw new IllegalArgumentException("Amount must be positive");
            }
        }
    }

    /**
     * Provider execution result.
     */
    record ExecutionResult(
            Outcome outcome,
            String providerReference,
            String failureCode,
            String failureMessage,
            Map<String, Object> providerData
    ) {
        public ExecutionResult {
            Objects.requireNonNull(outcome);
            Objects.requireNonNull(providerData);
            providerData = Map.copyOf(providerData);
        }

        public static ExecutionResult confirmed(String reference, Map<String, Object> data) {
            return new ExecutionResult(Outcome.CONFIRMED, reference, null, null, data);
        }

        public static ExecutionResult declined(String code, String message, Map<String, Object> data) {
            return new ExecutionResult(Outcome.DECLINED, null, code, message, data);
        }

        public static ExecutionResult failed(String code, String message, Map<String, Object> data) {
            return new ExecutionResult(Outcome.FAILED, null, code, message, data);
        }

        public static ExecutionResult pending(String reference, Map<String, Object> data) {
            return new ExecutionResult(Outcome.PENDING, reference, null, null, data);
        }

        public static ExecutionResult uncertain(Map<String, Object> data) {
            return new ExecutionResult(Outcome.UNCERTAIN, null, null, null, data);
        }
    }

    /**
     * Reconciliation result for uncertain Payments.
     */
    record ReconciliationResult(
            Outcome outcome,
            String providerReference,
            Map<String, Object> providerData
    ) {
        public ReconciliationResult {
            Objects.requireNonNull(outcome);
            Objects.requireNonNull(providerData);
            providerData = Map.copyOf(providerData);
        }
    }

    enum Outcome {
        CONFIRMED,
        DECLINED,
        FAILED,
        PENDING,
        UNCERTAIN,
        NOT_FOUND
    }
}
