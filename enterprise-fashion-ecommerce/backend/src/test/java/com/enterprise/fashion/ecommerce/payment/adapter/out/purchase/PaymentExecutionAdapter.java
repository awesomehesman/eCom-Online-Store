package com.enterprise.fashion.ecommerce.payment.adapter.out.purchase;

import java.util.Objects;

import com.enterprise.fashion.ecommerce.payment.application.usecase.ExecutePayment;
import com.enterprise.fashion.ecommerce.payment.domain.model.Payment;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.PaymentExecutionPort;

/**
 * Adapter bridging ExecutePayment use case to the PaymentExecutionPort contract.
 * Translates between Payment domain types and purchase-local evidence types.
 */
public final class PaymentExecutionAdapter implements PaymentExecutionPort {

    private final ExecutePayment executePayment;

    public PaymentExecutionAdapter(ExecutePayment executePayment) {
        this.executePayment = Objects.requireNonNull(executePayment);
    }

    @Override
    public ExecutionResult execute(ExecutionIntent intent) {
        return toExecutionResult(executePayment.execute(toIntent(intent)));
    }

    @Override
    public ExecutionResult observe(ExecutionIntent intent) {
        return toExecutionResult(executePayment.observe(toIntent(intent)));
    }

    private static ExecutePayment.Intent toIntent(ExecutionIntent intent) {
        return new ExecutePayment.Intent(intent.operationId(), intent.ownerId(), intent.checkoutId(),
                intent.amount(), intent.currency(), intent.providerId(), intent.correlation());
    }

    private ExecutionResult toExecutionResult(ExecutePayment.Result result) {
        return new ExecutionResult(
                toOutcome(result.outcome()),
                result.payment() != null ? toEvidence(result.payment()) : null,
                result.providerReference(),
                result.failureCode()
        );
    }

    private Outcome toOutcome(ExecutePayment.Outcome outcome) {
        return switch (outcome) {
            case CONFIRMED -> Outcome.CONFIRMED;
            case DECLINED -> Outcome.DECLINED;
            case FAILED -> Outcome.FAILED;
            case PENDING -> Outcome.PENDING;
            case UNCERTAIN -> Outcome.UNCERTAIN;
            case REPLAYED -> Outcome.REPLAYED;
            case CONFLICT -> Outcome.CONFLICT;
            case PROVIDER_UNAVAILABLE -> Outcome.PROVIDER_UNAVAILABLE;
            case CHECKOUT_CONFLICT -> Outcome.CHECKOUT_CONFLICT;
            case UNAVAILABLE -> Outcome.UNAVAILABLE;
            case INVALID -> Outcome.INVALID;
        };
    }

    private PaymentEvidence toEvidence(Payment payment) {
        return new PaymentEvidence(
                payment.paymentId(),
                payment.operationId(),
                payment.checkoutId(),
                payment.amount(),
                payment.currency(),
                toStatus(payment.status()),
                payment.createdAt(),
                payment.resolvedAt(),
                payment.providerReference()
        );
    }

    private Status toStatus(Payment.Status status) {
        return switch (status) {
            case INITIATED -> Status.INITIATED;
            case PENDING -> Status.PENDING;
            case CONFIRMED -> Status.CONFIRMED;
            case DECLINED -> Status.DECLINED;
            case FAILED -> Status.FAILED;
            case UNCERTAIN, DUPLICATE -> Status.UNCERTAIN;
        };
    }
}
