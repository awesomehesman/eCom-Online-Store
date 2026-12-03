package com.enterprise.fashion.ecommerce.payment.adapter.out.synthetic;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentProviderPort;

/**
 * Isolated server-side deterministic synthetic adapter per 05-D04.
 * "An isolated server-side deterministic synthetic adapter may exercise correlated, durable
 * Payment effects and success, decline, failure, pending, uncertainty, duplicate and
 * contradictory outcomes."
 *
 * This adapter is for testing only and isolated from normal runtime activation.
 * It supports deterministic outcomes based on correlation patterns.
 */
public final class SyntheticPaymentAdapter implements PaymentProviderPort {

    public static final String PROVIDER_ID = "synthetic_test";

    // Correlation patterns for deterministic outcomes
    public static final String SUCCESS_PATTERN = "success";
    public static final String DECLINE_PATTERN = "decline";
    public static final String FAIL_PATTERN = "fail";
    public static final String PENDING_PATTERN = "pending";
    public static final String UNCERTAIN_PATTERN = "uncertain";
    public static final String DUPLICATE_PATTERN = "duplicate";
    public static final String SLOW_PATTERN = "slow";
    public static final String TIMEOUT_PATTERN = "timeout";

    // Decline/failure codes
    public static final String INSUFFICIENT_FUNDS_CODE = "INSUFFICIENT_FUNDS";
    public static final String CARD_EXPIRED_CODE = "CARD_EXPIRED";
    public static final String PROVIDER_ERROR_CODE = "PROVIDER_ERROR";
    public static final String TIMEOUT_CODE = "TIMEOUT";

    // State storage for pending resolutions
    private final ConcurrentHashMap<UUID, PendingPayment> pendingPayments = new ConcurrentHashMap<>();
    private volatile boolean failAllExecutions = false;
    private volatile long artificialDelayMillis = 0;

    @Override
    public String providerId() {
        return PROVIDER_ID;
    }

    @Override
    public ExecutionResult execute(ExecutionRequest request) {
        Objects.requireNonNull(request);

        // Apply artificial delay if configured
        if (artificialDelayMillis > 0) {
            try {
                Thread.sleep(artificialDelayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ExecutionResult.uncertain(Map.of("interrupted", true));
            }
        }

        // Fail all executions if configured (for testing recovery)
        if (failAllExecutions) {
            return ExecutionResult.failed(PROVIDER_ERROR_CODE, "Synthetic provider forced failure",
                    Map.of("forced", true, "timestamp", Instant.now().toString()));
        }

        String correlation = request.correlation() != null ? request.correlation().toLowerCase() : "";

        // Duplicate detection
        var existing = pendingPayments.get(request.operationId());
        if (existing != null) {
            return ExecutionResult.pending(existing.reference(),
                    Map.of("duplicate", true, "originalTimestamp", existing.timestamp().toString()));
        }

        // Deterministic outcome based on correlation
        if (correlation.contains(TIMEOUT_PATTERN)) {
            // Simulate timeout - no response
            return ExecutionResult.uncertain(Map.of(
                    "reason", "timeout",
                    "timestamp", Instant.now().toString()
            ));
        }

        if (correlation.contains(UNCERTAIN_PATTERN)) {
            return ExecutionResult.uncertain(Map.of(
                    "reason", "provider_unavailable",
                    "timestamp", Instant.now().toString()
            ));
        }

        if (correlation.contains(DECLINE_PATTERN)) {
            String code = correlation.contains("funds") ? INSUFFICIENT_FUNDS_CODE : CARD_EXPIRED_CODE;
            return ExecutionResult.declined(code, "Synthetic decline: " + code, Map.of(
                    "code", code,
                    "timestamp", Instant.now().toString(),
                    "checkoutId", request.checkoutId().toString()
            ));
        }

        if (correlation.contains(FAIL_PATTERN)) {
            return ExecutionResult.failed(PROVIDER_ERROR_CODE, "Synthetic provider error", Map.of(
                    "code", PROVIDER_ERROR_CODE,
                    "timestamp", Instant.now().toString()
            ));
        }

        if (correlation.contains(PENDING_PATTERN)) {
            String reference = "PEND-" + request.paymentId().toString().substring(0, 8);
            pendingPayments.put(request.operationId(), new PendingPayment(
                    request.paymentId(), reference, Instant.now(), request.amount()
            ));
            return ExecutionResult.pending(reference, Map.of(
                    "reference", reference,
                    "timestamp", Instant.now().toString(),
                    "pollAfter", "5s"
            ));
        }

        // Default: success
        String reference = "SYN-" + UUID.randomUUID().toString().substring(0, 8);
        return ExecutionResult.confirmed(reference, Map.of(
                "reference", reference,
                "timestamp", Instant.now().toString(),
                "amount", request.amount().toString(),
                "currency", request.currency(),
                "checkoutId", request.checkoutId().toString()
        ));
    }

    @Override
    public ReconciliationResult reconcile(UUID paymentId, UUID operationId) {
        var pending = pendingPayments.get(operationId);
        if (pending == null) {
            return new ReconciliationResult(Outcome.NOT_FOUND, null, Map.of(
                    "operationId", operationId.toString(),
                    "timestamp", Instant.now().toString()
            ));
        }

        // For testing: pending payments resolve to confirmed after reconciliation
        pendingPayments.remove(operationId);
        return new ReconciliationResult(Outcome.CONFIRMED, pending.reference(), Map.of(
                "reference", pending.reference(),
                "originalTimestamp", pending.timestamp().toString(),
                "resolvedTimestamp", Instant.now().toString(),
                "amount", pending.amount().toString()
        ));
    }

    // Test control methods

    /**
     * Clears all pending payments for test isolation.
     */
    public void clearPendingPayments() {
        pendingPayments.clear();
    }

    /**
     * Forces all subsequent executions to fail until reset.
     */
    public void setFailAllExecutions(boolean fail) {
        this.failAllExecutions = fail;
    }

    /**
     * Sets artificial delay in milliseconds for execution.
     */
    public void setArtificialDelayMillis(long millis) {
        this.artificialDelayMillis = millis;
    }

    /**
     * Adds a pre-registered pending payment for duplicate testing.
     */
    public void addPendingPayment(UUID operationId, UUID paymentId, String reference) {
        pendingPayments.put(operationId, new PendingPayment(
                paymentId, reference, Instant.now(), java.math.BigDecimal.ZERO
        ));
    }

    private record PendingPayment(UUID paymentId, String reference, Instant timestamp, java.math.BigDecimal amount) {}
}
