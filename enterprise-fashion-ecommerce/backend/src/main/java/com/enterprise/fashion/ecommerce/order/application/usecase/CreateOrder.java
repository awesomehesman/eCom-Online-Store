package com.enterprise.fashion.ecommerce.order.application.usecase;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.order.application.port.out.OrderPersistencePort;
import com.enterprise.fashion.ecommerce.order.domain.model.Order;
import com.enterprise.fashion.ecommerce.order.domain.model.OrderLine;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Creates an Order from validated purchase evidence following 05-D01 and 05-D03.
 * Order creation binds exact commercial evidence from the acknowledged purchase.
 * No Payment execution occurs here; this establishes purchase intent for Payment-led orchestration.
 */
public final class CreateOrder {

    public enum Outcome {
        CREATED, REPLAYED, CONFLICT, EVIDENCE_MISMATCH, UNAVAILABLE, INVALID
    }

    public record Result(Outcome outcome, Order order) {
        public Result {
            Objects.requireNonNull(outcome);
            if (outcome == Outcome.CREATED || outcome == Outcome.REPLAYED) {
                Objects.requireNonNull(order, "Successful outcome requires Order");
            }
        }
    }

    public record Intent(
            UUID operationId,
            UUID ownerId,
            UUID checkoutId,
            UUID cartId,
            long cartRevision,
            UUID commercialQuoteId,
            java.util.List<LineIntent> lines
    ) {
        public Intent {
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(ownerId);
            Objects.requireNonNull(checkoutId);
            Objects.requireNonNull(cartId);
            Objects.requireNonNull(commercialQuoteId);
            Objects.requireNonNull(lines);
            if (cartRevision < 0) {
                throw new IllegalArgumentException("Invalid cart revision");
            }
            if (lines.isEmpty()) {
                throw new IllegalArgumentException("At least one line required");
            }
            lines = java.util.List.copyOf(lines);
        }
    }

    public record LineIntent(
            String productReference,
            String variantReference,
            int quantity,
            BigDecimal unitPrice,
            String productEvidence,
            String priceEvidence,
            UUID reservationId
    ) {
        public LineIntent {
            Objects.requireNonNull(productReference);
            Objects.requireNonNull(variantReference);
            Objects.requireNonNull(unitPrice);
            Objects.requireNonNull(productEvidence);
            Objects.requireNonNull(priceEvidence);
            Objects.requireNonNull(reservationId);
            if (quantity < 1 || unitPrice.signum() <= 0 || unitPrice.scale() != 2 || unitPrice.precision() > 12) {
                throw new IllegalArgumentException("Invalid line intent");
            }
        }
    }

    private final OrderPersistencePort persistence;
    private final Clock clock;
    private final TransactionOperations transactions;
    private final java.util.function.Predicate<Intent> authority;

    public CreateOrder(OrderPersistencePort persistence, Clock clock, TransactionOperations transactions,
            java.util.function.Predicate<Intent> authority) {
        this.persistence = Objects.requireNonNull(persistence);
        this.clock = Objects.requireNonNull(clock);
        this.transactions = Objects.requireNonNull(transactions);
        this.authority = Objects.requireNonNull(authority);
    }

    /**
     * Creates an Order from validated purchase intent. Idempotent: returns REPLAYED if
     * operation was already committed with matching evidence.
     *
     * @param intent The order creation intent with all required evidence (pre-validated by caller)
     */
    public Result execute(Intent intent) {
        if (intent == null) {
            return new Result(Outcome.INVALID, null);
        }

        try {
            if (!authority.test(intent)) return new Result(Outcome.EVIDENCE_MISMATCH, null);
            // Check for existing operation (idempotency)
            var existing = persistence.findOperation(intent.operationId());
            if (existing.isPresent()) {
                var order = persistence.findById(existing.get().orderId()).orElse(null);
                if (order != null && "CREATE".equals(existing.get().operationType()) && matches(intent, order)) {
                    return new Result(Outcome.REPLAYED, order);
                }
                return new Result(Outcome.CONFLICT, null);
            }

            // Check for existing Order for this checkout
            var existingOrder = persistence.findByCheckout(intent.checkoutId());
            if (existingOrder.isPresent()) {
                return new Result(Outcome.CONFLICT, null);
            }

            // Build Order from intent
            var order = buildOrder(intent);

            // Persist atomically
            return Objects.requireNonNull(transactions.execute(status -> {
                if (!persistence.create(order)) {
                    return new Result(Outcome.CONFLICT, null);
                }
                if (!persistence.recordOperation(order.orderId(), intent.operationId(), "CREATE",
                        java.util.Map.of("checkoutId", intent.checkoutId().toString(),
                                "cartRevision", intent.cartRevision()))) {
                    status.setRollbackOnly();
                    return new Result(Outcome.CONFLICT, null);
                }
                return new Result(Outcome.CREATED, order);
            }));

        } catch (DataAccessException | TransactionException unavailable) {
            return new Result(Outcome.UNAVAILABLE, null);
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return new Result(Outcome.INVALID, null);
        }
    }

    private static boolean matches(Intent intent, Order order) {
        if (!intent.ownerId().equals(order.ownerId()) || !intent.checkoutId().equals(order.checkoutId())
                || !intent.cartId().equals(order.cartId()) || intent.cartRevision() != order.cartRevision()
                || !intent.commercialQuoteId().equals(order.commercialQuoteId())
                || intent.lines().size() != order.lines().size()) return false;
        for (int index = 0; index < intent.lines().size(); index++) {
            var input = intent.lines().get(index);
            var stored = order.lines().get(index);
            if (!input.productReference().equals(stored.productReference())
                    || !input.variantReference().equals(stored.variantReference()) || input.quantity() != stored.quantity()
                    || !input.unitPrice().equals(stored.unitPrice()) || !input.productEvidence().equals(stored.productEvidence())
                    || !input.priceEvidence().equals(stored.priceEvidence())
                    || !input.reservationId().equals(stored.reservationId())) return false;
        }
        return true;
    }

    private Order buildOrder(Intent intent) {
        var orderLines = new ArrayList<OrderLine>();
        BigDecimal totalAmount = BigDecimal.ZERO;

        int lineNumber = 1;
        for (var lineIntent : intent.lines()) {
            BigDecimal lineAmount = lineIntent.unitPrice().multiply(BigDecimal.valueOf(lineIntent.quantity()));
            var orderLine = new OrderLine(
                    lineNumber++,
                    lineIntent.productReference(),
                    lineIntent.variantReference(),
                    lineIntent.quantity(),
                    lineIntent.unitPrice(),
                    lineAmount,
                    lineIntent.productEvidence(),
                    lineIntent.priceEvidence(),
                    lineIntent.reservationId(),
                    null // No commitment yet
            );
            orderLines.add(orderLine);
            totalAmount = totalAmount.add(lineAmount);
        }

        return new Order(
                UUID.randomUUID(),
                intent.ownerId(),
                intent.checkoutId(),
                intent.cartId(),
                intent.cartRevision(),
                intent.commercialQuoteId(),
                null, // No payment yet
                Order.Status.CREATED,
                totalAmount,
                "ZAR",
                clock.instant(),
                null,
                null,
                orderLines
        );
    }
}
