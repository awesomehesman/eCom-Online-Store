package com.enterprise.fashion.ecommerce.payment.application.usecase;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.payment.adapter.out.persistence.PaymentJdbcAdapter;
import com.enterprise.fashion.ecommerce.payment.adapter.out.synthetic.SyntheticPaymentAdapter;
import com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentPersistencePort;
import com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentProviderPort;
import com.enterprise.fashion.ecommerce.payment.domain.model.Payment;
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

/**
 * PRODUCT-05B: Payment execution through synthetic adapter exercising
 * success, decline, failure, pending, and uncertainty outcomes per 05-D04.
 */
@Tag("integration")
@SpringBootTest
@Testcontainers
class ExecutePaymentIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    private static final Instant NOW = Instant.parse("2026-01-15T10:00:00Z");

    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transactions;

    private PaymentPersistencePort persistence;
    private SyntheticPaymentAdapter syntheticAdapter;
    private ExecutePayment executePayment;
    private final Clock clock = Clock.fixed(NOW, ZoneId.of("UTC"));

    @BeforeEach
    void setup() {
        persistence = new PaymentJdbcAdapter(jdbc, transactions, new ObjectMapper());
        syntheticAdapter = new SyntheticPaymentAdapter();
        syntheticAdapter.clearPendingPayments();
        syntheticAdapter.setFailAllExecutions(false);

        executePayment = new ExecutePayment(
                persistence,
                Map.of(SyntheticPaymentAdapter.PROVIDER_ID, syntheticAdapter),
                clock,
                transactions,
                exact -> SyntheticPaymentAdapter.PROVIDER_ID.equals(exact.providerId())
        );
    }

    @Test
    void successfulPaymentConfirmsWithProviderReference() {
        // Given: Payment intent with success correlation
        var intent = new ExecutePayment.Intent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("550.00"),
                "ZAR",
                SyntheticPaymentAdapter.PROVIDER_ID,
                "success-test"
        );

        // When: Execute payment
        var result = executePayment.execute(intent);

        // Then: Payment confirmed
        assertThat(result.outcome()).isEqualTo(ExecutePayment.Outcome.CONFIRMED);
        assertThat(result.payment()).isNotNull();
        assertThat(result.payment().status()).isEqualTo(Payment.Status.CONFIRMED);
        assertThat(result.providerReference()).startsWith("SYN-");

        // And: Evidence recorded
        var evidence = persistence.findEvidence(result.payment().paymentId());
        assertThat(evidence).hasSizeGreaterThanOrEqualTo(2); // initiation + confirmation
    }

    @Test
    void declinedPaymentPreservesFailureEvidence() {
        // Given: Payment intent with decline correlation
        var intent = new ExecutePayment.Intent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("150.00"),
                "ZAR",
                SyntheticPaymentAdapter.PROVIDER_ID,
                "decline-funds-test"
        );

        // When: Execute payment
        var result = executePayment.execute(intent);

        // Then: Payment declined with failure code
        assertThat(result.outcome()).isEqualTo(ExecutePayment.Outcome.DECLINED);
        assertThat(result.payment().status()).isEqualTo(Payment.Status.DECLINED);
        assertThat(result.failureCode()).isEqualTo(SyntheticPaymentAdapter.INSUFFICIENT_FUNDS_CODE);

        // And: Evidence preserved
        var evidence = persistence.findEvidence(result.payment().paymentId());
        assertThat(evidence).anyMatch(e -> e.type().name().equals("DECLINE"));
    }

    @Test
    void failedPaymentPreservesProviderError() {
        // Given: Payment intent with failure correlation
        var intent = new ExecutePayment.Intent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("100.00"),
                "ZAR",
                SyntheticPaymentAdapter.PROVIDER_ID,
                "fail-test"
        );

        // When: Execute payment
        var result = executePayment.execute(intent);

        // Then: Payment failed
        assertThat(result.outcome()).isEqualTo(ExecutePayment.Outcome.FAILED);
        assertThat(result.payment().status()).isEqualTo(Payment.Status.FAILED);
        assertThat(result.failureCode()).isEqualTo(SyntheticPaymentAdapter.PROVIDER_ERROR_CODE);
    }

    @Test
    void pendingPaymentAwaitsFurtherResolution() {
        // Given: Payment intent with pending correlation
        var intent = new ExecutePayment.Intent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("200.00"),
                "ZAR",
                SyntheticPaymentAdapter.PROVIDER_ID,
                "pending-test"
        );

        // When: Execute payment
        var result = executePayment.execute(intent);

        // Then: Payment pending
        assertThat(result.outcome()).isEqualTo(ExecutePayment.Outcome.PENDING);
        assertThat(result.payment().status()).isEqualTo(Payment.Status.PENDING);
        assertThat(result.providerReference()).startsWith("PEND-");
    }

    @Test
    void uncertainOutcomeRecordsForReconciliation() {
        // Given: Payment intent with uncertainty correlation
        var intent = new ExecutePayment.Intent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("300.00"),
                "ZAR",
                SyntheticPaymentAdapter.PROVIDER_ID,
                "uncertain-test"
        );

        // When: Execute payment
        var result = executePayment.execute(intent);

        // Then: Payment uncertain
        assertThat(result.outcome()).isEqualTo(ExecutePayment.Outcome.UNCERTAIN);
        assertThat(result.payment().status()).isEqualTo(Payment.Status.UNCERTAIN);

        // And: Needs reconciliation (evidence recorded for future reconciliation)
        var evidence = persistence.findEvidence(result.payment().paymentId());
        assertThat(evidence).anyMatch(e -> e.type().name().equals("TIMEOUT"));
    }

    @Test
    void idempotentReplayReturnsExistingPayment() {
        // Given: Existing successful payment
        var operationId = UUID.randomUUID();
        var intent = new ExecutePayment.Intent(
                operationId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("100.00"),
                "ZAR",
                SyntheticPaymentAdapter.PROVIDER_ID,
                "success-test"
        );

        var firstResult = executePayment.execute(intent);
        assertThat(firstResult.outcome()).isEqualTo(ExecutePayment.Outcome.CONFIRMED);

        // When: Replay with same operation ID
        var secondResult = executePayment.execute(intent);

        // Then: Returns replayed result
        assertThat(secondResult.outcome()).isEqualTo(ExecutePayment.Outcome.REPLAYED);
        assertThat(secondResult.payment().paymentId()).isEqualTo(firstResult.payment().paymentId());
    }

    @Test
    void duplicateCheckoutPaymentConflicts() {
        // Given: Confirmed payment for checkout
        var checkoutId = UUID.randomUUID();
        var firstIntent = new ExecutePayment.Intent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                checkoutId,
                new BigDecimal("100.00"),
                "ZAR",
                SyntheticPaymentAdapter.PROVIDER_ID,
                "success-test"
        );
        var firstResult = executePayment.execute(firstIntent);
        assertThat(firstResult.outcome()).isEqualTo(ExecutePayment.Outcome.CONFIRMED);

        // When: Attempt second payment for same checkout
        var secondIntent = new ExecutePayment.Intent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                checkoutId,
                new BigDecimal("100.00"),
                "ZAR",
                SyntheticPaymentAdapter.PROVIDER_ID,
                "success-test"
        );
        var secondResult = executePayment.execute(secondIntent);

        // Then: Conflict - checkout already has confirmed payment
        assertThat(secondResult.outcome()).isEqualTo(ExecutePayment.Outcome.CHECKOUT_CONFLICT);
    }

    @Test
    void paymentPersistsBeforeProviderExecution() {
        // Given: Synthetic adapter configured to fail all
        syntheticAdapter.setFailAllExecutions(true);

        var intent = new ExecutePayment.Intent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("100.00"),
                "ZAR",
                SyntheticPaymentAdapter.PROVIDER_ID,
                "any-correlation"
        );

        var checkingProvider = new PaymentProviderPort() {
            @Override public String providerId() { return syntheticAdapter.providerId(); }

            @Override public ExecutionResult execute(ExecutionRequest request) {
                assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                        .isActualTransactionActive()).isFalse();
                var separateRead = new TransactionTemplate(transactions.getTransactionManager());
                separateRead.setPropagationBehavior(
                        org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                Long committed = separateRead.execute(status -> jdbc.sql("""
                        SELECT count(*) FROM payment.payment_attempt a
                          JOIN payment.payment_evidence e ON e.payment_id = a.payment_id
                         WHERE a.payment_id = :payment AND a.operation_id = :operation
                           AND a.status = 'INITIATED' AND e.evidence_type = 'INITIATION'
                        """).param("payment", request.paymentId()).param("operation", request.operationId())
                        .query(Long.class).single());
                assertThat(committed).isEqualTo(1L);
                return syntheticAdapter.execute(request);
            }

            @Override public ReconciliationResult reconcile(UUID paymentId, UUID operationId) {
                return syntheticAdapter.reconcile(paymentId, operationId);
            }
        };
        var owner = new ExecutePayment(persistence, Map.of(checkingProvider.providerId(), checkingProvider),
                clock, transactions, intent::equals);
        var result = owner.execute(intent);

        // Then: Payment failed but record exists
        assertThat(result.outcome()).isEqualTo(ExecutePayment.Outcome.FAILED);
        assertThat(result.payment()).isNotNull();

        // And: Payment was persisted before provider call (per 05-D04)
        var persisted = persistence.findById(result.payment().paymentId());
        assertThat(persisted).isPresent();
    }

    @Test
    void rolledBackInitiationCannotCallProvider() {
        var candidate = new ExecutePayment.Intent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("100.00"), "ZAR", SyntheticPaymentAdapter.PROVIDER_ID, "rolled-back-initiation");
        var counted = new java.util.concurrent.atomic.AtomicInteger();
        var provider = new PaymentProviderPort() {
            @Override public String providerId() { return syntheticAdapter.providerId(); }

            @Override public ExecutionResult execute(ExecutionRequest request) {
                counted.incrementAndGet();
                return syntheticAdapter.execute(request);
            }

            @Override public ReconciliationResult reconcile(UUID paymentId, UUID operationId) {
                return syntheticAdapter.reconcile(paymentId, operationId);
            }
        };
        var rollback = new TransactionTemplate(transactions.getTransactionManager()) {
            @Override
            public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
                return super.execute(status -> {
                    T result = action.doInTransaction(status);
                    status.setRollbackOnly();
                    return result;
                });
            }
        };
        var owner = new ExecutePayment(persistence, Map.of(provider.providerId(), provider), clock, rollback, candidate::equals);
        assertThat(owner.execute(candidate).outcome()).isEqualTo(ExecutePayment.Outcome.UNAVAILABLE);
        assertThat(counted.get()).isZero();
        assertThat(persistence.findByOperation(candidate.operationId())).isEmpty();
    }

    @Test
    void rejectsInvalidPrecision() {
        // When/Then: Amount with more than 2 decimal places throws at construction
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
            new ExecutePayment.Intent(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    new BigDecimal("100.555"),
                    "ZAR",
                    SyntheticPaymentAdapter.PROVIDER_ID,
                    "success-test"
            )
        );
    }
}
