package com.enterprise.fashion.ecommerce.order.adapter.out.purchase;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import com.enterprise.fashion.ecommerce.order.application.port.out.OrderPersistencePort;
import com.enterprise.fashion.ecommerce.order.application.usecase.CreateOrder;
import com.enterprise.fashion.ecommerce.order.domain.model.Order;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.OrderCreationPort;

/**
 * Adapter bridging CreateOrder use case and OrderPersistencePort to the OrderCreationPort contract.
 * Translates between Order domain types and purchase-local evidence types.
 */
public final class OrderCreationAdapter implements OrderCreationPort {

    private final CreateOrder createOrder;
    private final OrderPersistencePort persistence;

    public OrderCreationAdapter(CreateOrder createOrder, OrderPersistencePort persistence) {
        this.createOrder = Objects.requireNonNull(createOrder);
        this.persistence = Objects.requireNonNull(persistence);
    }

    @Override
    public CreationResult create(CreationIntent intent) {
        var lineIntents = intent.lines().stream()
                .map(line -> new CreateOrder.LineIntent(
                        line.productReference(),
                        line.variantReference(),
                        line.quantity(),
                        line.unitPrice(),
                        line.productEvidence(),
                        line.priceEvidence(),
                        line.reservationId()))
                .toList();

        var useCaseIntent = new CreateOrder.Intent(
                intent.operationId(),
                intent.ownerId(),
                intent.checkoutId(),
                intent.cartId(),
                intent.cartRevision(),
                intent.commercialQuoteId(),
                lineIntents
        );

        var result = createOrder.execute(useCaseIntent);
        return toCreationResult(result);
    }

    @Override
    public void updateWithPayment(UUID orderId, UUID paymentId, Status newStatus) {
        var order = persistence.findById(orderId)
                .orElseThrow(() -> new IllegalStateException("Order not found: " + orderId));

        var updated = order.withPaymentId(paymentId).withStatus(toDomainStatus(newStatus));
        persistence.update(updated);
    }

    @Override
    public OrderEvidence confirmWithInventory(UUID orderId, Instant confirmedAt) {
        var order = persistence.findById(orderId)
                .orElseThrow(() -> new IllegalStateException("Order not found: " + orderId));

        // withConfirmation sets both status=CONFIRMED and confirmedAt atomically
        var confirmed = order.withConfirmation(confirmedAt);
        persistence.update(confirmed);

        return toEvidence(confirmed);
    }

    private CreationResult toCreationResult(CreateOrder.Result result) {
        return new CreationResult(
                toOutcome(result.outcome()),
                result.order() != null ? toEvidence(result.order()) : null
        );
    }

    private Outcome toOutcome(CreateOrder.Outcome outcome) {
        return switch (outcome) {
            case CREATED -> Outcome.CREATED;
            case REPLAYED -> Outcome.REPLAYED;
            case CONFLICT -> Outcome.CONFLICT;
            case EVIDENCE_MISMATCH -> Outcome.EVIDENCE_MISMATCH;
            case UNAVAILABLE -> Outcome.UNAVAILABLE;
            case INVALID -> Outcome.INVALID;
        };
    }

    private OrderEvidence toEvidence(Order order) {
        var lineEvidence = order.lines().stream()
                .map(line -> new LineEvidence(
                        line.lineNumber(),
                        line.productReference(),
                        line.variantReference(),
                        line.quantity(),
                        line.unitPrice(),
                        line.lineAmount(),
                        line.reservationId()))
                .collect(Collectors.toList());

        return new OrderEvidence(
                order.orderId(),
                order.ownerId(),
                order.checkoutId(),
                order.cartId(),
                order.cartRevision(),
                order.commercialQuoteId(),
                order.paymentId(),
                toPortStatus(order.status()),
                order.totalAmount(),
                order.currency(),
                order.createdAt(),
                order.confirmedAt(),
                lineEvidence
        );
    }

    private Status toPortStatus(Order.Status status) {
        return switch (status) {
            case CREATED -> Status.CREATED;
            case PAYMENT_PENDING -> Status.PAYMENT_PENDING;
            case PAYMENT_CONFIRMED -> Status.PAYMENT_CONFIRMED;
            case COMMITTED -> Status.COMMITTED;
            case CONFIRMED -> Status.CONFIRMED;
            case FAILED -> Status.FAILED;
        };
    }

    private Order.Status toDomainStatus(Status status) {
        return switch (status) {
            case CREATED -> Order.Status.CREATED;
            case PAYMENT_PENDING -> Order.Status.PAYMENT_PENDING;
            case PAYMENT_CONFIRMED -> Order.Status.PAYMENT_CONFIRMED;
            case COMMITTED -> Order.Status.COMMITTED;
            case CONFIRMED -> Order.Status.CONFIRMED;
            case FAILED -> Order.Status.FAILED;
        };
    }
}
