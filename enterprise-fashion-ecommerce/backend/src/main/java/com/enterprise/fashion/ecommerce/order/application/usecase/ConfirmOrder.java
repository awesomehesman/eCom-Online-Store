package com.enterprise.fashion.ecommerce.order.application.usecase;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.order.application.port.out.OrderPersistencePort;
import com.enterprise.fashion.ecommerce.order.domain.model.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Order-owned confirmation from independently observed owner evidence. */
public final class ConfirmOrder {
    public record PaymentProof(UUID payment, UUID checkout, BigDecimal amount, String currency, boolean successful) {}
    public record CommitmentProof(UUID order, int line, UUID reservation, UUID operation,
            String product, String variant, int quantity, boolean outstanding) {}

    public record Request(UUID operation, UUID order, UUID owner, UUID payment, List<UUID> commitments) {
        public Request {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(order);
            Objects.requireNonNull(owner);
            Objects.requireNonNull(payment);
            commitments = List.copyOf(commitments);
            if (commitments.isEmpty() || commitments.stream().distinct().count() != commitments.size()) {
                throw new IllegalArgumentException("Exact distinct commitment identities required");
            }
        }
    }

    public interface Evidence {
        boolean permits(Request request);
        Optional<PaymentProof> payment(UUID identity);
        Optional<CommitmentProof> commitment(UUID operation);
    }

    private final Evidence evidence;
    private final OrderPersistencePort store;
    private final TransactionOperations transactions;
    private final Clock clock;

    public ConfirmOrder(Evidence evidence, OrderPersistencePort store, TransactionOperations transactions, Clock clock) {
        this.evidence = Objects.requireNonNull(evidence);
        this.store = Objects.requireNonNull(store);
        this.transactions = Objects.requireNonNull(transactions);
        this.clock = Objects.requireNonNull(clock);
    }

    public Optional<Order> execute(Request request) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Order confirmation requires an owner-local transaction");
        }
        try {
            if (!evidence.permits(request)) return Optional.empty();
            var snapshot = store.findById(request.order()).filter(order -> order.ownerId().equals(request.owner()))
                    .orElse(null);
            if (snapshot == null) return Optional.empty();
            var operation = store.findOperation(request.operation());
            if (operation.isPresent()) {
                return operation.get().orderId().equals(request.order())
                        && "CONFIRM".equals(operation.get().operationType())
                        && snapshot.status() == Order.Status.CONFIRMED
                        && request.payment().equals(snapshot.paymentId())
                        && orderProofMatches(request, operation.get().evidence()) ? Optional.of(snapshot) : Optional.empty();
            }
            if (snapshot.isTerminal() || !currentEvidenceMatches(request, snapshot)) return Optional.empty();
            return Objects.requireNonNull(transactions.execute(transaction -> {
                if (!store.findById(snapshot.orderId()).filter(snapshot::equals).isPresent()) return Optional.empty();
                var confirmed = snapshot.withPaymentId(request.payment()).withConfirmation(clock.instant());
                if (!store.update(confirmed) || !store.recordOperation(confirmed.orderId(), request.operation(), "CONFIRM",
                        java.util.Map.of("request", request))) {
                    transaction.setRollbackOnly();
                    return Optional.empty();
                }
                return Optional.of(confirmed);
            }));
        } catch (DataAccessException | TransactionException unavailable) {
            return Optional.empty();
        }
    }

    private boolean orderProofMatches(Request request, Object saved) {
        if (!(saved instanceof java.util.Map<?, ?> fields)
                || !(fields.get("request") instanceof java.util.Map<?, ?> binding)
                || !(binding.get("commitments") instanceof List<?> commitments)) return false;
        return commitments.equals(request.commitments().stream().map(UUID::toString).toList());
    }

    private boolean currentEvidenceMatches(Request request, Order order) {
        var payment = evidence.payment(request.payment()).orElse(null);
        if (payment == null || !payment.successful() || !request.payment().equals(payment.payment())
                || !order.checkoutId().equals(payment.checkout())
                || !order.currency().equals(payment.currency()) || !order.totalAmount().equals(payment.amount())
                || order.lines().size() != request.commitments().size()) return false;
        for (int index = 0; index < order.lines().size(); index++) {
            var line = order.lines().get(index);
            var operation = request.commitments().get(index);
            var proof = evidence.commitment(operation).orElse(null);
            if (proof == null || !proof.outstanding() || !order.orderId().equals(proof.order())
                    || line.lineNumber() != proof.line() || !line.reservationId().equals(proof.reservation())
                    || !operation.equals(proof.operation()) || line.quantity() != proof.quantity()
                    || !line.productReference().equals(proof.product())
                    || !line.variantReference().equals(proof.variant())) return false;
        }
        return true;
    }
}
