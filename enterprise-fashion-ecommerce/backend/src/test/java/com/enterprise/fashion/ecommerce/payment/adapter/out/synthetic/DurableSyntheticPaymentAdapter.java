package com.enterprise.fashion.ecommerce.payment.adapter.out.synthetic;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentProviderPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;

/** An isolated provider ledger with no network or financial effects. */
public final class DurableSyntheticPaymentAdapter implements PaymentProviderPort {
    public enum Scenario { SUCCESS, DECLINE, FAILURE, PENDING, LOST_ACKNOWLEDGEMENT }

    private final JdbcClient jdbc;
    private final TransactionOperations transactions;
    private final Scenario scenario;
    private final java.util.concurrent.atomic.AtomicInteger invocations = new java.util.concurrent.atomic.AtomicInteger();

    public DurableSyntheticPaymentAdapter(JdbcClient jdbc, TransactionOperations transactions, Scenario scenario) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.transactions = Objects.requireNonNull(transactions);
        this.scenario = Objects.requireNonNull(scenario);
        jdbc.sql("CREATE SCHEMA IF NOT EXISTS fixture_payment").update();
        jdbc.sql("""
                CREATE TABLE IF NOT EXISTS fixture_payment.effect (
                    operation_id UUID PRIMARY KEY,
                    payment_id UUID NOT NULL UNIQUE,
                    checkout_id UUID NOT NULL,
                    amount NUMERIC(12, 2) NOT NULL,
                    currency TEXT NOT NULL CHECK (currency = 'ZAR'),
                    outcome TEXT NOT NULL
                )
                """).update();
    }

    @Override public String providerId() { return SyntheticPaymentAdapter.PROVIDER_ID; }

    public int executionInvocations() { return invocations.get(); }

    @Override
    public ExecutionResult execute(ExecutionRequest request) {
        invocations.incrementAndGet();
        var outcome = switch (scenario) {
            case SUCCESS, LOST_ACKNOWLEDGEMENT -> Outcome.CONFIRMED;
            case DECLINE -> Outcome.DECLINED;
            case FAILURE -> Outcome.FAILED;
            case PENDING -> Outcome.PENDING;
        };
        var effect = transactions.execute(status -> {
            jdbc.sql("""
                    INSERT INTO fixture_payment.effect (operation_id, payment_id, checkout_id, amount, currency, outcome)
                    VALUES (:operation, :payment, :checkout, :amount, :currency, :outcome)
                    ON CONFLICT DO NOTHING
                    """).param("operation", request.operationId()).param("payment", request.paymentId())
                    .param("checkout", request.checkoutId()).param("amount", request.amount())
                    .param("currency", request.currency()).param("outcome", outcome.name()).update();
            return find(request.operationId());
        });
        if (effect == null || !effect.matches(request) || scenario == Scenario.LOST_ACKNOWLEDGEMENT) {
            return ExecutionResult.uncertain(Map.of());
        }
        return switch (effect.outcome()) {
            case CONFIRMED -> ExecutionResult.confirmed(reference(request.operationId()), Map.of());
            case DECLINED -> ExecutionResult.declined("SYNTHETIC_DECLINE", null, Map.of());
            case FAILED -> ExecutionResult.failed("SYNTHETIC_FAILURE", null, Map.of());
            case PENDING -> ExecutionResult.pending(reference(request.operationId()), Map.of());
            default -> ExecutionResult.uncertain(Map.of());
        };
    }

    @Override
    public ReconciliationResult reconcile(UUID paymentId, UUID operationId) {
        var known = find(operationId);
        if (known == null) return new ReconciliationResult(Outcome.NOT_FOUND, null, Map.of());
        if (!known.payment().equals(paymentId)) return new ReconciliationResult(Outcome.UNCERTAIN, null, Map.of());
        return new ReconciliationResult(known.outcome(), reference(operationId), Map.of());
    }

    public boolean confirmPending(ExecutionRequest original) {
        return jdbc.sql("""
                UPDATE fixture_payment.effect SET outcome = 'CONFIRMED'
                 WHERE operation_id = :operation AND payment_id = :payment AND checkout_id = :checkout
                   AND amount = :amount AND currency = :currency AND outcome = 'PENDING'
                """).param("operation", original.operationId()).param("payment", original.paymentId())
                .param("checkout", original.checkoutId()).param("amount", original.amount())
                .param("currency", original.currency()).update() == 1;
    }

    private Effect find(UUID operation) {
        return jdbc.sql("SELECT payment_id, checkout_id, amount, currency, outcome FROM fixture_payment.effect WHERE operation_id = :id")
                .param("id", operation).query((row, index) -> new Effect(row.getObject("payment_id", UUID.class),
                        row.getObject("checkout_id", UUID.class), row.getBigDecimal("amount"), row.getString("currency"),
                        Outcome.valueOf(row.getString("outcome")))).optional().orElse(null);
    }

    private static String reference(UUID operation) { return "synthetic-" + operation; }

    private record Effect(UUID payment, UUID checkout, BigDecimal amount, String currency, Outcome outcome) {
        boolean matches(ExecutionRequest expected) {
            return payment.equals(expected.paymentId()) && checkout.equals(expected.checkoutId())
                    && amount.equals(expected.amount()) && currency.equals(expected.currency());
        }
    }
}
