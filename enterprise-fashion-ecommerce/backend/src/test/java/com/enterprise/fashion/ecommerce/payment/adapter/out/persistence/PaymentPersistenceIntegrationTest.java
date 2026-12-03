package com.enterprise.fashion.ecommerce.payment.adapter.out.persistence;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentPersistencePort;
import com.enterprise.fashion.ecommerce.payment.domain.model.Payment;
import com.enterprise.fashion.ecommerce.payment.domain.model.PaymentEvidence;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PRODUCT-05B: Payment persistence with provider-neutral architecture,
 * immutable evidence trails, and durable Payment effects.
 */
@Tag("integration")
@SpringBootTest
@Testcontainers
class PaymentPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    private static final Instant NOW = Instant.parse("2026-01-15T10:00:00Z");

    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transactions;

    private PaymentPersistencePort persistence;
    private final Clock clock = Clock.fixed(NOW, ZoneId.of("UTC"));

    @BeforeEach
    void setup() {
        persistence = new PaymentJdbcAdapter(jdbc, transactions, new ObjectMapper());
    }

    @Test
    void createAndRetrievePaymentWithProviderNeutralBinding() {
        // Given: Payment with exact amount
        UUID paymentId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID checkoutId = UUID.randomUUID();

        var payment = new Payment(paymentId, operationId, ownerId, checkoutId, null,
                "synthetic_test", new BigDecimal("550.00"), "ZAR", Payment.Status.INITIATED,
                NOW, null, null, null, null);

        // When: Create payment
        boolean created = persistence.create(payment);

        // Then: Payment persisted with exact amount binding
        assertThat(created).isTrue();

        var retrieved = persistence.findById(paymentId);
        assertThat(retrieved).isPresent();
        assertThat(retrieved.get().paymentId()).isEqualTo(paymentId);
        assertThat(retrieved.get().operationId()).isEqualTo(operationId);
        assertThat(retrieved.get().amount()).isEqualByComparingTo("550.00");
        assertThat(retrieved.get().providerId()).isEqualTo("synthetic_test");
    }

    @Test
    void duplicateOperationConflicts() {
        // Given: Existing payment
        UUID operationId = UUID.randomUUID();
        var firstPayment = createTestPayment(UUID.randomUUID(), operationId, UUID.randomUUID());
        assertThat(persistence.create(firstPayment)).isTrue();

        // When: Attempt to create another payment with same operation
        var secondPayment = createTestPayment(UUID.randomUUID(), operationId, UUID.randomUUID());
        boolean created = persistence.create(secondPayment);

        // Then: Conflict - returns false
        assertThat(created).isFalse();

        // And: Original payment preserved
        var byOperation = persistence.findByOperation(operationId);
        assertThat(byOperation).isPresent();
        assertThat(byOperation.get().paymentId()).isEqualTo(firstPayment.paymentId());
    }

    @Test
    void oneConfirmedPaymentPerCheckout() {
        // Given: Confirmed payment for checkout
        UUID checkoutId = UUID.randomUUID();
        var firstPayment = createTestPayment(UUID.randomUUID(), UUID.randomUUID(), checkoutId);
        persistence.create(firstPayment);

        var confirmed = firstPayment.withConfirmation(NOW.plusSeconds(30), "REF-001");
        persistence.update(confirmed);

        // Then: Can find confirmed payment by checkout
        var byCheckout = persistence.findConfirmedByCheckout(checkoutId);
        assertThat(byCheckout).isPresent();
        assertThat(byCheckout.get().paymentId()).isEqualTo(firstPayment.paymentId());
        assertThat(byCheckout.get().status()).isEqualTo(Payment.Status.CONFIRMED);
    }

    @Test
    void paymentIdentityAndAmountAreImmutable() {
        // Given: Payment
        var payment = createTestPayment(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        persistence.create(payment);

        // When/Then: Attempt to modify amount fails (database trigger)
        assertThatThrownBy(() ->
            jdbc.sql("UPDATE payment.payment_attempt SET amount = 999.99 WHERE payment_id = ?")
                .param(payment.paymentId())
                .update()
        ).hasMessageContaining("immutable");
    }

    @Test
    void terminalPaymentStatusIsImmutable() {
        // Given: Confirmed payment
        var payment = createTestPayment(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        persistence.create(payment);

        var confirmed = payment.withConfirmation(NOW.plusSeconds(30), "REF-001");
        persistence.update(confirmed);

        // When/Then: Attempt to change status fails (database trigger)
        assertThatThrownBy(() ->
            jdbc.sql("UPDATE payment.payment_attempt SET status = 'DECLINED' WHERE payment_id = ?")
                .param(payment.paymentId())
                .update()
        ).hasMessageContaining("immutable");
    }

    @Test
    void paymentEvidenceChainIsImmutable() {
        // Given: Payment with evidence
        var payment = createTestPayment(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        persistence.create(payment);

        var initEvidence = PaymentEvidence.initiation(payment.paymentId(), NOW,
                Map.of("checkoutId", payment.checkoutId().toString()));
        persistence.recordEvidence(initEvidence);

        // When/Then: Attempt to modify evidence fails (database trigger)
        assertThatThrownBy(() ->
            jdbc.sql("UPDATE payment.payment_evidence SET evidence_type = 'CONFIRMATION' WHERE payment_id = ?")
                .param(payment.paymentId())
                .update()
        ).hasMessageContaining("immutable");

        // And: Evidence can be retrieved
        var evidence = persistence.findEvidence(payment.paymentId());
        assertThat(evidence).hasSize(1);
        assertThat(evidence.get(0).type()).isEqualTo(PaymentEvidence.EvidenceType.INITIATION);
    }

    @Test
    void paymentProgressionWithMultipleEvidenceRecords() {
        // Given: Payment
        var payment = createTestPayment(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        persistence.create(payment);

        // When: Record evidence chain
        persistence.recordEvidence(PaymentEvidence.initiation(payment.paymentId(), NOW,
                Map.of("provider", "synthetic_test")));

        var pending = payment.withStatus(Payment.Status.PENDING, null)
                .withProviderReference("PEND-123");
        persistence.update(pending);

        persistence.recordEvidence(new PaymentEvidence(payment.paymentId(), UUID.randomUUID(),
                PaymentEvidence.EvidenceType.PROVIDER_CALLBACK, NOW.plusSeconds(30),
                Map.of("reference", "PEND-123", "status", "pending")));

        var confirmed = pending.withConfirmation(NOW.plusSeconds(60), "CONF-456");
        persistence.update(confirmed);

        persistence.recordEvidence(PaymentEvidence.confirmation(payment.paymentId(), NOW.plusSeconds(60),
                Map.of("reference", "CONF-456", "status", "confirmed")));

        // Then: Full evidence chain preserved
        var evidence = persistence.findEvidence(payment.paymentId());
        assertThat(evidence).hasSize(3);
        assertThat(evidence.get(0).type()).isEqualTo(PaymentEvidence.EvidenceType.INITIATION);
        assertThat(evidence.get(1).type()).isEqualTo(PaymentEvidence.EvidenceType.PROVIDER_CALLBACK);
        assertThat(evidence.get(2).type()).isEqualTo(PaymentEvidence.EvidenceType.CONFIRMATION);
    }

    @Test
    void providerDescriptorsExistWithDisabledFutureProviders() {
        // Then: Synthetic provider exists but disabled
        var synthetic = persistence.findProvider("synthetic_test");
        assertThat(synthetic).isPresent();
        assertThat(synthetic.get().isSynthetic()).isTrue();
        assertThat(synthetic.get().enabled()).isFalse();
        assertThat(synthetic.get().operational()).isFalse();

        // And: Future providers exist but disabled (per 05-D05)
        var ozow = persistence.findProvider("ozow");
        assertThat(ozow).isPresent();
        assertThat(ozow.get().enabled()).isFalse();
        assertThat(ozow.get().isAvailable()).isFalse();

        // And: No providers available for operation
        var available = persistence.findAvailableProviders();
        assertThat(available).isEmpty();
    }

    @Test
    void committedOperationIdempotency() {
        // Given: Payment
        var payment = createTestPayment(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        persistence.create(payment);

        UUID operationId = UUID.randomUUID();

        // When: Record operation twice
        boolean first = persistence.recordOperation(payment.paymentId(), operationId,
                "CONFIRM", "confirmed:REF-001");
        boolean second = persistence.recordOperation(payment.paymentId(), operationId,
                "CONFIRM", "confirmed:REF-001");

        // Then: First succeeds, second returns false (conflict)
        assertThat(first).isTrue();
        assertThat(second).isFalse();

        // And: Operation can be found
        var found = persistence.findOperation(operationId);
        assertThat(found).isPresent();
        assertThat(found.get().paymentId()).isEqualTo(payment.paymentId());
        assertThat(found.get().operationType()).isEqualTo("CONFIRM");
    }

    private Payment createTestPayment(UUID paymentId, UUID operationId, UUID checkoutId) {
        return new Payment(paymentId, operationId, UUID.randomUUID(), checkoutId, null,
                "synthetic_test", new BigDecimal("100.00"), "ZAR", Payment.Status.INITIATED,
                NOW, null, null, null, null);
    }
}
