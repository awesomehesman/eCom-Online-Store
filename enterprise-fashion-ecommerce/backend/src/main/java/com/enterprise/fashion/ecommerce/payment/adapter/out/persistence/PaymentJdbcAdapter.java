package com.enterprise.fashion.ecommerce.payment.adapter.out.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentPersistencePort;
import com.enterprise.fashion.ecommerce.payment.domain.model.Payment;
import com.enterprise.fashion.ecommerce.payment.domain.model.PaymentEvidence;
import com.enterprise.fashion.ecommerce.payment.domain.model.ProviderDescriptor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Payment persistence adapter using Spring JdbcClient.
 * Maintains immutable Payment evidence and audit trails.
 */
public final class PaymentJdbcAdapter implements PaymentPersistencePort {

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper objectMapper;

    public PaymentJdbcAdapter(JdbcClient jdbc, TransactionTemplate transactions, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean create(Payment payment) {
        int rows = jdbc.sql("""
                INSERT INTO payment.payment_attempt (
                    payment_id, operation_id, owner_id, checkout_id, order_id,
                    provider_id, amount, currency, status, created_at,
                    resolved_at, provider_reference, failure_code, failure_message
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """)
                .param(payment.paymentId())
                .param(payment.operationId())
                .param(payment.ownerId())
                .param(payment.checkoutId())
                .param(payment.orderId())
                .param(payment.providerId())
                .param(payment.amount())
                .param(payment.currency())
                .param(payment.status().name())
                .param(Timestamp.from(payment.createdAt()))
                .param(payment.resolvedAt() != null ? Timestamp.from(payment.resolvedAt()) : null)
                .param(payment.providerReference())
                .param(payment.failureCode())
                .param(payment.failureMessage())
                .update();
        return rows > 0;
    }

    @Override
    public Optional<Payment> findById(UUID paymentId) {
        return jdbc.sql("""
                SELECT payment_id, operation_id, owner_id, checkout_id, order_id,
                       provider_id, amount, currency, status, created_at,
                       resolved_at, provider_reference, failure_code, failure_message
                FROM payment.payment_attempt
                WHERE payment_id = ?
                """)
                .param(paymentId)
                .query((rs, rowNum) -> new Payment(
                        UUID.fromString(rs.getString("payment_id")),
                        UUID.fromString(rs.getString("operation_id")),
                        UUID.fromString(rs.getString("owner_id")),
                        UUID.fromString(rs.getString("checkout_id")),
                        rs.getString("order_id") != null ? UUID.fromString(rs.getString("order_id")) : null,
                        rs.getString("provider_id"),
                        rs.getBigDecimal("amount"),
                        rs.getString("currency"),
                        Payment.Status.valueOf(rs.getString("status")),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("resolved_at") != null ? rs.getTimestamp("resolved_at").toInstant() : null,
                        rs.getString("provider_reference"),
                        rs.getString("failure_code"),
                        rs.getString("failure_message")
                ))
                .optional();
    }

    @Override
    public Optional<Payment> findByOperation(UUID operationId) {
        return jdbc.sql("""
                SELECT payment_id, operation_id, owner_id, checkout_id, order_id,
                       provider_id, amount, currency, status, created_at,
                       resolved_at, provider_reference, failure_code, failure_message
                FROM payment.payment_attempt
                WHERE operation_id = ?
                """)
                .param(operationId)
                .query((rs, rowNum) -> new Payment(
                        UUID.fromString(rs.getString("payment_id")),
                        UUID.fromString(rs.getString("operation_id")),
                        UUID.fromString(rs.getString("owner_id")),
                        UUID.fromString(rs.getString("checkout_id")),
                        rs.getString("order_id") != null ? UUID.fromString(rs.getString("order_id")) : null,
                        rs.getString("provider_id"),
                        rs.getBigDecimal("amount"),
                        rs.getString("currency"),
                        Payment.Status.valueOf(rs.getString("status")),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("resolved_at") != null ? rs.getTimestamp("resolved_at").toInstant() : null,
                        rs.getString("provider_reference"),
                        rs.getString("failure_code"),
                        rs.getString("failure_message")
                ))
                .optional();
    }

    @Override
    public Optional<Payment> findConfirmedByCheckout(UUID checkoutId) {
        return jdbc.sql("""
                SELECT payment_id, operation_id, owner_id, checkout_id, order_id,
                       provider_id, amount, currency, status, created_at,
                       resolved_at, provider_reference, failure_code, failure_message
                FROM payment.payment_attempt
                WHERE checkout_id = ? AND status = 'CONFIRMED'
                """)
                .param(checkoutId)
                .query((rs, rowNum) -> new Payment(
                        UUID.fromString(rs.getString("payment_id")),
                        UUID.fromString(rs.getString("operation_id")),
                        UUID.fromString(rs.getString("owner_id")),
                        UUID.fromString(rs.getString("checkout_id")),
                        rs.getString("order_id") != null ? UUID.fromString(rs.getString("order_id")) : null,
                        rs.getString("provider_id"),
                        rs.getBigDecimal("amount"),
                        rs.getString("currency"),
                        Payment.Status.valueOf(rs.getString("status")),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("resolved_at") != null ? rs.getTimestamp("resolved_at").toInstant() : null,
                        rs.getString("provider_reference"),
                        rs.getString("failure_code"),
                        rs.getString("failure_message")
                ))
                .optional();
    }

    @Override
    public boolean update(Payment payment) {
        int rows = jdbc.sql("""
                UPDATE payment.payment_attempt
                SET order_id = ?, status = ?, resolved_at = ?,
                    provider_reference = ?, failure_code = ?, failure_message = ?
                WHERE payment_id = ?
                """)
                .param(payment.orderId())
                .param(payment.status().name())
                .param(payment.resolvedAt() != null ? Timestamp.from(payment.resolvedAt()) : null)
                .param(payment.providerReference())
                .param(payment.failureCode())
                .param(payment.failureMessage())
                .param(payment.paymentId())
                .update();
        return rows > 0;
    }

    @Override
    public Optional<UUID> lockAttempt(UUID paymentId) {
        return jdbc.sql("SELECT attempt_id FROM payment.payment_attempt WHERE payment_id = :payment FOR UPDATE")
                .param("payment", paymentId).query(UUID.class).optional();
    }

    @Override
    public boolean recordFinancialResult(Payment payment) {
        if (payment.status() != Payment.Status.CONFIRMED) return false;
        return jdbc.sql("""
                INSERT INTO payment.financial_transaction
                    (transaction_id, payment_id, attempt_id, operation_id, amount, currency, provider_reference, recorded_at)
                SELECT :transaction, payment_id, attempt_id, operation_id, amount, currency, provider_reference, resolved_at
                  FROM payment.payment_attempt
                 WHERE payment_id = :id AND operation_id = :operation AND status = 'CONFIRMED'
                ON CONFLICT DO NOTHING
                """).param("transaction", UUID.randomUUID()).param("id", payment.paymentId())
                .param("operation", payment.operationId()).update() == 1;
    }

    @Override
    public boolean recordEvidence(PaymentEvidence evidence) {
        try {
            String providerDataJson = objectMapper.writeValueAsString(evidence.providerData());
            int rows = jdbc.sql("""
                    INSERT INTO payment.payment_evidence (
                        payment_id, evidence_id, evidence_type, recorded_at, provider_data
                    ) VALUES (?, ?, ?, ?, ?::jsonb)
                    ON CONFLICT (payment_id, evidence_id) DO NOTHING
                    """)
                    .param(evidence.paymentId())
                    .param(evidence.evidenceId())
                    .param(evidence.type().name())
                    .param(Timestamp.from(evidence.recordedAt()))
                    .param(providerDataJson)
                    .update();
            return rows > 0;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid provider data", e);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<PaymentEvidence> findEvidence(UUID paymentId) {
        return jdbc.sql("""
                SELECT payment_id, evidence_id, evidence_type, recorded_at, provider_data
                FROM payment.payment_evidence
                WHERE payment_id = ?
                ORDER BY recorded_at
                """)
                .param(paymentId)
                .query((rs, rowNum) -> {
                    try {
                        Map<String, Object> data = objectMapper.readValue(
                                rs.getString("provider_data"), Map.class);
                        return new PaymentEvidence(
                                UUID.fromString(rs.getString("payment_id")),
                                UUID.fromString(rs.getString("evidence_id")),
                                PaymentEvidence.EvidenceType.valueOf(rs.getString("evidence_type")),
                                rs.getTimestamp("recorded_at").toInstant(),
                                data
                        );
                    } catch (JsonProcessingException e) {
                        throw new IllegalStateException("Invalid provider data", e);
                    }
                })
                .list();
    }

    @Override
    public boolean recordOperation(UUID paymentId, UUID operationId, String operationType, String correlation) {
        int rows = jdbc.sql("""
                INSERT INTO payment.committed_operation (
                    payment_id, operation_id, operation_type, correlation
                ) VALUES (?, ?, ?, ?)
                ON CONFLICT (operation_id) DO NOTHING
                """)
                .param(paymentId)
                .param(operationId)
                .param(operationType)
                .param(correlation)
                .update();
        return rows > 0;
    }

    @Override
    public Optional<CommittedOperation> findOperation(UUID operationId) {
        return jdbc.sql("""
                SELECT payment_id, operation_id, operation_type
                FROM payment.committed_operation
                WHERE operation_id = ?
                """)
                .param(operationId)
                .query((rs, rowNum) -> new CommittedOperation(
                        UUID.fromString(rs.getString("payment_id")),
                        UUID.fromString(rs.getString("operation_id")),
                        rs.getString("operation_type")
                ))
                .optional();
    }

    @Override
    public Optional<ProviderDescriptor> findProvider(String providerId) {
        return jdbc.sql("""
                SELECT provider_id, display_name, method_category, adapter_type,
                       enabled, operational, created_at
                FROM payment.provider_descriptor
                WHERE provider_id = ?
                """)
                .param(providerId)
                .query((rs, rowNum) -> new ProviderDescriptor(
                        rs.getString("provider_id"),
                        rs.getString("display_name"),
                        ProviderDescriptor.MethodCategory.valueOf(rs.getString("method_category")),
                        ProviderDescriptor.AdapterType.valueOf(rs.getString("adapter_type")),
                        rs.getBoolean("enabled"),
                        rs.getBoolean("operational"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .optional();
    }

    @Override
    public List<ProviderDescriptor> findAvailableProviders() {
        return jdbc.sql("""
                SELECT provider_id, display_name, method_category, adapter_type,
                       enabled, operational, created_at
                FROM payment.provider_descriptor
                WHERE enabled = TRUE AND operational = TRUE
                ORDER BY display_name
                """)
                .query((rs, rowNum) -> new ProviderDescriptor(
                        rs.getString("provider_id"),
                        rs.getString("display_name"),
                        ProviderDescriptor.MethodCategory.valueOf(rs.getString("method_category")),
                        ProviderDescriptor.AdapterType.valueOf(rs.getString("adapter_type")),
                        rs.getBoolean("enabled"),
                        rs.getBoolean("operational"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();
    }
}
