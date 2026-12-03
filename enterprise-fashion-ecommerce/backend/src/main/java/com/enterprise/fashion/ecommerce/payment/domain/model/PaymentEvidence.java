package com.enterprise.fashion.ecommerce.payment.domain.model;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable Payment evidence record for audit trail.
 */
public record PaymentEvidence(
        UUID paymentId,
        UUID evidenceId,
        EvidenceType type,
        Instant recordedAt,
        Map<String, Object> providerData
) {
    public enum EvidenceType {
        INITIATION,
        PROVIDER_CALLBACK,
        PROVIDER_QUERY,
        RECONCILIATION,
        TIMEOUT,
        CONFIRMATION,
        DECLINE,
        FAILURE
    }

    public PaymentEvidence {
        Objects.requireNonNull(paymentId, "Payment ID required");
        Objects.requireNonNull(evidenceId, "Evidence ID required");
        Objects.requireNonNull(type, "Evidence type required");
        Objects.requireNonNull(recordedAt, "Recorded timestamp required");
        Objects.requireNonNull(providerData, "Provider data required");
        providerData = Map.copyOf(providerData);
    }

    public static PaymentEvidence initiation(UUID paymentId, Instant timestamp, Map<String, Object> data) {
        return new PaymentEvidence(paymentId, UUID.randomUUID(), EvidenceType.INITIATION, timestamp, data);
    }

    public static PaymentEvidence confirmation(UUID paymentId, Instant timestamp, Map<String, Object> data) {
        return new PaymentEvidence(paymentId, UUID.randomUUID(), EvidenceType.CONFIRMATION, timestamp, data);
    }

    public static PaymentEvidence decline(UUID paymentId, Instant timestamp, Map<String, Object> data) {
        return new PaymentEvidence(paymentId, UUID.randomUUID(), EvidenceType.DECLINE, timestamp, data);
    }

    public static PaymentEvidence failure(UUID paymentId, Instant timestamp, Map<String, Object> data) {
        return new PaymentEvidence(paymentId, UUID.randomUUID(), EvidenceType.FAILURE, timestamp, data);
    }
}
