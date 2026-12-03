package com.enterprise.fashion.ecommerce.payment.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.payment.domain.model.Payment;
import com.enterprise.fashion.ecommerce.payment.domain.model.PaymentEvidence;
import com.enterprise.fashion.ecommerce.payment.domain.model.ProviderDescriptor;

/**
 * Payment persistence port following hexagonal architecture.
 */
public interface PaymentPersistencePort {

    /**
     * Creates a new Payment. Returns false if a Payment with this operation already exists.
     */
    boolean create(Payment payment);

    /**
     * Finds a Payment by its unique identifier.
     */
    Optional<Payment> findById(UUID paymentId);

    /**
     * Finds a Payment by its operation identifier (for idempotency).
     */
    Optional<Payment> findByOperation(UUID operationId);

    /**
     * Finds a confirmed Payment for a checkout.
     */
    Optional<Payment> findConfirmedByCheckout(UUID checkoutId);

    /**
     * Updates a Payment's status. Returns false if revision conflict.
     */
    boolean update(Payment payment);

    /**
     * Records Payment evidence. Returns false if already recorded.
     */
    boolean recordEvidence(PaymentEvidence evidence);

    Optional<UUID> lockAttempt(UUID paymentId);

    boolean recordFinancialResult(Payment payment);

    /**
     * Finds all evidence for a Payment.
     */
    List<PaymentEvidence> findEvidence(UUID paymentId);

    /**
     * Records a committed operation for idempotency.
     */
    boolean recordOperation(UUID paymentId, UUID operationId, String operationType, String correlation);

    /**
     * Checks if an operation was already committed.
     */
    Optional<CommittedOperation> findOperation(UUID operationId);

    /**
     * Finds a provider by its identifier.
     */
    Optional<ProviderDescriptor> findProvider(String providerId);

    /**
     * Finds all available providers (enabled and operational).
     */
    List<ProviderDescriptor> findAvailableProviders();

    record CommittedOperation(UUID paymentId, UUID operationId, String operationType) {}
}
