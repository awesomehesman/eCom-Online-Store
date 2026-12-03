package com.enterprise.fashion.ecommerce.payment.application.usecase;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

import com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentPersistencePort;
import com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentProviderPort;
import com.enterprise.fashion.ecommerce.payment.domain.model.Payment;
import com.enterprise.fashion.ecommerce.payment.domain.model.PaymentEvidence;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Executes a Payment through the provider-neutral architecture following 05-D03 and 05-D04.
 *
 * "Persist original operation identities before cross-owner effects. Reconcile before retry.
 * Successful Payment followed by Order or Inventory failure preserves purchase and Payment
 * evidence, withholds confirmation and blocks replacement."
 */
public final class ExecutePayment {

    public enum Outcome {
        CONFIRMED, DECLINED, FAILED, PENDING, UNCERTAIN,
        REPLAYED, CONFLICT, PROVIDER_UNAVAILABLE, CHECKOUT_CONFLICT, UNAVAILABLE, INVALID
    }

    public record Result(Outcome outcome, Payment payment, String providerReference, String failureCode) {
        public Result {
            Objects.requireNonNull(outcome);
            if (outcome == Outcome.CONFIRMED || outcome == Outcome.DECLINED ||
                outcome == Outcome.PENDING || outcome == Outcome.REPLAYED) {
                Objects.requireNonNull(payment);
            }
        }
    }

    public record Intent(
            UUID operationId,
            UUID ownerId,
            UUID checkoutId,
            BigDecimal amount,
            String currency,
            String providerId,
            String correlation
    ) {
        public Intent {
            Objects.requireNonNull(operationId, "Operation ID required");
            Objects.requireNonNull(ownerId, "Owner ID required");
            Objects.requireNonNull(checkoutId, "Checkout ID required");
            Objects.requireNonNull(amount, "Amount required");
            Objects.requireNonNull(currency, "Currency required");
            Objects.requireNonNull(providerId, "Provider ID required");
            if (amount.signum() <= 0) {
                throw new IllegalArgumentException("Amount must be positive");
            }
            if (amount.scale() != 2 || !"ZAR".equals(currency) || amount.precision() > 12) {
                throw new IllegalArgumentException("Exact two-decimal ZAR amount required");
            }
        }
    }

    private final PaymentPersistencePort persistence;
    private final Map<String, PaymentProviderPort> providers;
    private final Clock clock;
    private final TransactionOperations transactions;
    private final Predicate<Intent> controlledAuthority;

    public ExecutePayment(PaymentPersistencePort persistence, Map<String, PaymentProviderPort> providers,
            Clock clock, TransactionOperations transactions, Predicate<Intent> controlledAuthority) {
        this.persistence = Objects.requireNonNull(persistence);
        this.providers = Map.copyOf(providers);
        this.clock = Objects.requireNonNull(clock);
        this.transactions = Objects.requireNonNull(transactions);
        this.controlledAuthority = Objects.requireNonNull(controlledAuthority);
    }

    /**
     * Executes a Payment. Per 05-D04:
     * - Persists operation identity before provider execution
     * - Reconciles before retry on uncertain outcomes
     * - Preserves Payment evidence on success even if subsequent steps fail
     */
    public Result execute(Intent intent) {
        if (intent == null) {
            return new Result(Outcome.INVALID, null, null, null);
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return new Result(Outcome.UNAVAILABLE, null, null, null);
        }

        try {
            var descriptor = persistence.findProvider(intent.providerId()).orElse(null);
            var provider = providers.get(intent.providerId());
            if (descriptor == null || provider == null || !intent.providerId().equals(provider.providerId())
                    || !descriptor.isSynthetic() || !controlledAuthority.test(intent)) {
                return new Result(Outcome.PROVIDER_UNAVAILABLE, null, null, null);
            }
            var existing = persistence.findByOperation(intent.operationId());
            if (existing.isPresent()) return replay(intent, existing.get(), provider);
            var existingConfirmed = persistence.findConfirmedByCheckout(intent.checkoutId());
            if (existingConfirmed.isPresent()) return new Result(Outcome.CHECKOUT_CONFLICT, null, null, null);

            // Create Payment record BEFORE provider execution (05-D04)
            var payment = new Payment(
                    UUID.randomUUID(),
                    intent.operationId(),
                    intent.ownerId(),
                    intent.checkoutId(),
                    null, // No order yet
                    intent.providerId(),
                    intent.amount(),
                    intent.currency(),
                    Payment.Status.INITIATED,
                    clock.instant(),
                    null, null, null, null
            );

            // Persist Payment before cross-owner effects
            var createResult = transactions.execute(status -> {
                if (!persistence.create(payment)) {
                    return false;
                }
                if (!persistence.recordEvidence(PaymentEvidence.initiation(payment.paymentId(), clock.instant(),
                        Map.of("checkoutId", intent.checkoutId().toString(),
                                "amount", intent.amount().toString(),
                                "provider", intent.providerId(), "correlation", correlation(intent))))) {
                    status.setRollbackOnly();
                    return false;
                }
                return true;
            });

            if (!Boolean.TRUE.equals(createResult)) {
                return new Result(Outcome.CONFLICT, null, null, null);
            }

            // Check durable initiation before the effect-capable call.
            var committed = persistence.findByOperation(intent.operationId())
                    .filter(candidate -> candidate.paymentId().equals(payment.paymentId()) && matches(intent, candidate));
            if (committed.isEmpty()) return new Result(Outcome.UNAVAILABLE, null, null, null);

            var request = new PaymentProviderPort.ExecutionRequest(
                    payment.paymentId(),
                    payment.operationId(),
                    intent.checkoutId(),
                    intent.amount(),
                    intent.currency(),
                    intent.correlation()
            );

            PaymentProviderPort.ExecutionResult providerResult;
            try {
                providerResult = provider.execute(request);
            } catch (Exception e) {
                // Provider failure - mark uncertain
                return handleUncertain(payment, Map.of("reason", "dispatch-unavailable"));
            }

            return transactions.execute(status -> {
                persistence.lockAttempt(payment.paymentId()).orElseThrow();
                var current = persistence.findByOperation(intent.operationId()).orElseThrow();
                if (hasEvidenceConflict(persistence.findEvidence(current.paymentId()))) {
                    return new Result(Outcome.CONFLICT, null, null, null);
                }
                if (terminal(current)) return new Result(Outcome.REPLAYED, current, current.providerReference(), null);
                return applyOutcome(current, providerResult);
            });

        } catch (DataAccessException | TransactionException unavailable) {
            return new Result(Outcome.UNAVAILABLE, null, null, null);
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return new Result(Outcome.INVALID, null, null, null);
        }
    }

    /** Reconcile a recorded attempt without ever invoking the effect-capable provider operation. */
    public Result observe(Intent intent) {
        try {
            var descriptor = persistence.findProvider(intent.providerId()).orElse(null);
            var provider = providers.get(intent.providerId());
            if (descriptor == null || !descriptor.isSynthetic() || provider == null
                    || !intent.providerId().equals(provider.providerId()) || !controlledAuthority.test(intent)) {
                return new Result(Outcome.PROVIDER_UNAVAILABLE, null, null, null);
            }
            return persistence.findByOperation(intent.operationId()).map(found -> replay(intent, found, provider))
                    .orElse(new Result(Outcome.UNCERTAIN, null, null, null));
        } catch (RuntimeException unavailable) {
            return new Result(Outcome.UNCERTAIN, null, null, null);
        }
    }

    public record ProviderEvidence(UUID evidence, UUID payment, UUID attempt, UUID operation,
            String reference, BigDecimal amount, String currency, PaymentProviderPort.Outcome outcome) {
        public ProviderEvidence {
            Objects.requireNonNull(evidence);
            Objects.requireNonNull(payment);
            Objects.requireNonNull(attempt);
            Objects.requireNonNull(operation);
            Objects.requireNonNull(amount);
            Objects.requireNonNull(currency);
            Objects.requireNonNull(outcome);
            if (reference == null || !reference.matches("[A-Za-z0-9._:-]{1,128}")
                    || !currency.matches("[A-Z]{3}") || amount.precision() > 12 || amount.scale() != 2) {
                throw new IllegalArgumentException("Invalid controlled provider evidence");
            }
        }

        Map<String, Object> binding() {
            return Map.of("payment", payment.toString(), "attempt", attempt.toString(), "operation", operation.toString(),
                    "reference", reference, "amount", amount.toPlainString(), "currency", currency, "outcome", outcome.name());
        }
    }

    public enum EvidenceDisposition { RECORDED, REPLAYED, CONFLICT, DENIED, UNAVAILABLE }

    /** Accepts evidence from an explicitly admitted controlled provider composition. */
    public EvidenceDisposition acceptProviderEvidence(Intent intent, ProviderEvidence incoming,
            Predicate<ProviderEvidence> deliveryAuthority) {
        try {
            var descriptor = persistence.findProvider(intent.providerId()).orElse(null);
            var provider = providers.get(intent.providerId());
            if (descriptor == null || !descriptor.isSynthetic() || provider == null
                    || !intent.providerId().equals(provider.providerId())
                    || !controlledAuthority.test(intent) || !deliveryAuthority.test(incoming)) {
                return EvidenceDisposition.DENIED;
            }
            return transactions.execute(status -> {
                var original = persistence.findByOperation(intent.operationId()).orElse(null);
                if (original == null || !matches(intent, original)) return EvidenceDisposition.DENIED;
                var attempt = persistence.lockAttempt(original.paymentId()).orElseThrow();
                var current = persistence.findByOperation(intent.operationId()).orElseThrow();
                var history = persistence.findEvidence(current.paymentId());
                var prior = history.stream().filter(evidence -> evidence.evidenceId().equals(incoming.evidence())).findFirst();
                if (prior.isPresent() && prior.get().type() == PaymentEvidence.EvidenceType.PROVIDER_CALLBACK
                        && prior.get().providerData().equals(incoming.binding())) return EvidenceDisposition.REPLAYED;

                var recordedReferences = history.stream()
                        .filter(evidence -> evidence.type() == PaymentEvidence.EvidenceType.PROVIDER_CALLBACK)
                        .map(evidence -> evidence.providerData().get("reference"));
                if (prior.isPresent() || recordedReferences.anyMatch(reference -> !incoming.reference().equals(reference))
                        || !incoming.payment().equals(current.paymentId())
                        || !incoming.attempt().equals(attempt) || !incoming.operation().equals(current.operationId())
                        || !incoming.amount().equals(current.amount()) || !incoming.currency().equals(current.currency())
                        || (current.providerReference() != null && !current.providerReference().equals(incoming.reference()))
                        || (terminal(current) && !current.status().name().equals(incoming.outcome().name()))) {
                    var data = new java.util.HashMap<String, Object>(incoming.binding());
                    data.put("classification", "PROVIDER_EVIDENCE_CONFLICT");
                    data.put("evidence", incoming.evidence().toString());
                    if (history.stream().noneMatch(evidence -> evidence.providerData().equals(data))) {
                        persistence.recordEvidence(new PaymentEvidence(current.paymentId(), UUID.randomUUID(),
                                PaymentEvidence.EvidenceType.RECONCILIATION, clock.instant(), data));
                    }
                    return EvidenceDisposition.CONFLICT;
                }
                if (hasEvidenceConflict(history)) return EvidenceDisposition.CONFLICT;
                persistence.recordEvidence(new PaymentEvidence(current.paymentId(), incoming.evidence(),
                        PaymentEvidence.EvidenceType.PROVIDER_CALLBACK, clock.instant(), incoming.binding()));
                if (!terminal(current) && incoming.outcome() != PaymentProviderPort.Outcome.NOT_FOUND) {
                    applyOutcome(current, new PaymentProviderPort.ExecutionResult(incoming.outcome(), incoming.reference(),
                            switch (incoming.outcome()) {
                                case DECLINED -> "PROVIDER_DECLINED";
                                case FAILED -> "PROVIDER_FAILED";
                                default -> null;
                            }, null, Map.of()));
                }
                return EvidenceDisposition.RECORDED;
            });
        } catch (DataAccessException | TransactionException | IllegalStateException unavailable) {
            return EvidenceDisposition.UNAVAILABLE;
        }
    }

    private static boolean terminal(Payment payment) {
        return switch (payment.status()) {
            case CONFIRMED, DECLINED, FAILED -> true;
            default -> false;
        };
    }

    private static boolean hasEvidenceConflict(java.util.List<PaymentEvidence> history) {
        return history.stream().anyMatch(evidence ->
                "PROVIDER_EVIDENCE_CONFLICT".equals(evidence.providerData().get("classification")));
    }

    private boolean matches(Intent intent, Payment payment) {
        return payment.ownerId().equals(intent.ownerId()) && payment.checkoutId().equals(intent.checkoutId())
                && payment.providerId().equals(intent.providerId()) && payment.currency().equals(intent.currency())
                && payment.amount().equals(intent.amount())
                && persistence.findEvidence(payment.paymentId()).stream().anyMatch(evidence ->
                        evidence.type() == PaymentEvidence.EvidenceType.INITIATION
                                && correlation(intent).equals(evidence.providerData().get("correlation")));
    }

    private Result replay(Intent intent, Payment payment, PaymentProviderPort provider) {
        return transactions.execute(status -> {
            persistence.lockAttempt(payment.paymentId()).orElseThrow();
            return reconcileLocked(intent, persistence.findByOperation(intent.operationId()).orElseThrow(), provider);
        });
    }

    private Result reconcileLocked(Intent intent, Payment payment, PaymentProviderPort provider) {
        if (!matches(intent, payment)) return new Result(Outcome.CONFLICT, null, null, null);
        if (hasEvidenceConflict(persistence.findEvidence(payment.paymentId()))) {
            return new Result(Outcome.CONFLICT, null, null, null);
        }
        if (terminal(payment)) {
            return new Result(Outcome.REPLAYED, payment, payment.providerReference(), null);
        }
        try {
            var observed = provider.reconcile(payment.paymentId(), payment.operationId());
            return switch (observed.outcome()) {
                case CONFIRMED -> applyOutcome(payment, PaymentProviderPort.ExecutionResult.confirmed(
                        observed.providerReference(), Map.of()));
                case DECLINED -> handleDeclined(payment,
                        PaymentProviderPort.ExecutionResult.declined("PROVIDER_DECLINED", null, Map.of()));
                case FAILED -> handleFailed(payment,
                        PaymentProviderPort.ExecutionResult.failed("PROVIDER_FAILED", null, Map.of()));
                case PENDING -> new Result(Outcome.PENDING, payment, observed.providerReference(), null);
                default -> new Result(Outcome.UNCERTAIN, payment, null, null);
            };
        } catch (RuntimeException unavailable) {
            return new Result(Outcome.UNCERTAIN, payment, null, null);
        }
    }

    private static String correlation(Intent intent) {
        return intent.correlation() == null ? "" : intent.correlation();
    }

    private Result applyOutcome(Payment payment, PaymentProviderPort.ExecutionResult result) {
        if (result == null) return handleUncertain(payment, Map.of("reason", "missing-outcome"));
        return switch (result.outcome()) {
            case CONFIRMED -> {
                if (result.providerReference() == null || !result.providerReference().matches("[A-Za-z0-9._:-]{1,128}")) {
                    yield handleUncertain(payment, Map.of("reason", "invalid-confirmation"));
                }
                yield handleConfirmed(payment, result);
            }
            case DECLINED -> handleDeclined(payment, result);
            case FAILED -> handleFailed(payment, result);
            case PENDING -> handlePending(payment, result);
            case UNCERTAIN, NOT_FOUND -> handleUncertain(payment, Map.of("reason", "unknown-outcome"));
        };
    }

    private Result handleConfirmed(Payment payment, PaymentProviderPort.ExecutionResult result) {
        var confirmed = payment.withConfirmation(clock.instant(), result.providerReference());
        return transactions.execute(status -> {
            if (!persistence.update(confirmed) || !persistence.recordFinancialResult(confirmed)) {
                throw new IllegalStateException("Payment evidence changed");
            }
            persistence.recordEvidence(PaymentEvidence.confirmation(payment.paymentId(), clock.instant(),
                    Map.of("outcome", result.outcome().name())));
            if (!persistence.recordOperation(payment.paymentId(), payment.operationId(), "CONFIRM",
                    "confirmed:" + result.providerReference())) throw new IllegalStateException("Payment operation evidence already exists");
            return new Result(Outcome.CONFIRMED, confirmed, result.providerReference(), null);
        });
    }

    private Result handleDeclined(Payment payment, PaymentProviderPort.ExecutionResult result) {
        var declined = payment.withDecline(result.failureCode(), null, clock.instant());
        return transactions.execute(status -> {
            if (!persistence.update(declined)) throw new IllegalStateException("Payment evidence changed");
            persistence.recordEvidence(PaymentEvidence.decline(payment.paymentId(), clock.instant(),
                    Map.of("outcome", result.outcome().name())));
            if (!persistence.recordOperation(payment.paymentId(), payment.operationId(), "DECLINE",
                    "declined:" + result.failureCode())) throw new IllegalStateException("Payment operation evidence already exists");
            return new Result(Outcome.DECLINED, declined, null, result.failureCode());
        });
    }

    private Result handleFailed(Payment payment, PaymentProviderPort.ExecutionResult result) {
        var failed = payment.withFailure(result.failureCode(), null, clock.instant());
        return transactions.execute(status -> {
            if (!persistence.update(failed)) throw new IllegalStateException("Payment evidence changed");
            persistence.recordEvidence(PaymentEvidence.failure(payment.paymentId(), clock.instant(),
                    Map.of("outcome", result.outcome().name())));
            if (!persistence.recordOperation(payment.paymentId(), payment.operationId(), "FAIL",
                    "failed:" + result.failureCode())) throw new IllegalStateException("Payment operation evidence already exists");
            return new Result(Outcome.FAILED, failed, null, result.failureCode());
        });
    }

    private Result handlePending(Payment payment, PaymentProviderPort.ExecutionResult result) {
        var pending = payment.withStatus(Payment.Status.PENDING, null)
                .withProviderReference(result.providerReference());
        return transactions.execute(status -> {
            if (!persistence.update(pending)) throw new IllegalStateException("Payment evidence changed");
            persistence.recordEvidence(new PaymentEvidence(payment.paymentId(), UUID.randomUUID(),
                    PaymentEvidence.EvidenceType.INITIATION, clock.instant(), Map.of("outcome", result.outcome().name())));
            return new Result(Outcome.PENDING, pending, result.providerReference(), null);
        });
    }

    private Result handleUncertain(Payment payment, Map<String, Object> data) {
        var uncertain = payment.withStatus(Payment.Status.UNCERTAIN, null);
        return transactions.execute(status -> {
            if (!persistence.update(uncertain)) throw new IllegalStateException("Payment evidence changed");
            persistence.recordEvidence(new PaymentEvidence(payment.paymentId(), UUID.randomUUID(),
                    PaymentEvidence.EvidenceType.TIMEOUT, clock.instant(), data));
            return new Result(Outcome.UNCERTAIN, uncertain, null, null);
        });
    }
}
