package com.enterprise.fashion.ecommerce.checkout.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.checkout.application.port.out.CheckoutObservationPort;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.CheckoutObservationPort.CheckoutState;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.CheckoutObservationPort.LineEvidence;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.InventoryCommitmentPort;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.OrderCreationPort;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.PaymentExecutionPort;

/**
 * Payment-led purchase orchestration following 05-D03:
 *
 * "Durable purchase authority precedes Payment execution. Validated Payment success precedes
 * Order creation. Exact Order-bound Inventory commitment and independent Order-owned
 * confirmation evidence precede confirmation. Inventory atomically replaces each active hold
 * with its outstanding commitment without double subtraction or increased availability."
 *
 * Flow: READY Checkout → Payment Execution → Order Creation → Inventory Commitment → Confirmation
 *
 * Per 05-D04: "Successful Payment followed by Order or Inventory failure preserves purchase and
 * Payment evidence, withholds confirmation and blocks replacement. No automatic Payment, refund,
 * reversal, cancellation or unauthorized commitment release follows."
 */
public final class PurchaseOrchestration {

    public enum Outcome {
        CONFIRMED, PAYMENT_PENDING, PAYMENT_DECLINED, PAYMENT_FAILED,
        ORDER_CREATION_FAILED, COMMITMENT_FAILED, CHECKOUT_NOT_READY,
        EVIDENCE_MISMATCH, PROVIDER_UNAVAILABLE, UNAVAILABLE, INVALID
    }

    public record Result(
            Outcome outcome,
            UUID purchaseId,
            PaymentExecutionPort.PaymentEvidence payment,
            OrderCreationPort.OrderEvidence order,
            String failureReason
    ) {
        public Result {
            Objects.requireNonNull(outcome);
        }

        public boolean isSuccessful() {
            return outcome == Outcome.CONFIRMED;
        }

        public boolean isPending() {
            return outcome == Outcome.PAYMENT_PENDING;
        }

        public boolean requiresRecovery() {
            return outcome == Outcome.ORDER_CREATION_FAILED || outcome == Outcome.COMMITMENT_FAILED;
        }
    }

    public record PurchaseIntent(
            UUID operationId,
            UUID ownerId,
            UUID cartId,
            UUID checkoutId,
            String providerId,
            String correlation
    ) {
        public PurchaseIntent {
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(ownerId);
            Objects.requireNonNull(cartId);
            Objects.requireNonNull(checkoutId);
            Objects.requireNonNull(providerId);
        }
    }

    /** Only the isolated composition can supply an exact, durably accepted purchase claim. */
    @FunctionalInterface
    public interface Claims {
        Optional<ControlledCheckout.PurchaseClaim> observe(PurchaseIntent request);
    }

    private final Claims claims;
    private final PaymentExecutionPort paymentExecution;
    private final OrderCreationPort orderCreation;
    private final InventoryCommitmentPort inventoryCommitment;
    private final Clock clock;

    public PurchaseOrchestration(Claims claims,
            PaymentExecutionPort paymentExecution, OrderCreationPort orderCreation,
            InventoryCommitmentPort inventoryCommitment, Clock clock) {
        this.claims = Objects.requireNonNull(claims);
        this.paymentExecution = Objects.requireNonNull(paymentExecution);
        this.orderCreation = Objects.requireNonNull(orderCreation);
        this.inventoryCommitment = Objects.requireNonNull(inventoryCommitment);
        this.clock = Objects.requireNonNull(clock);
    }

    /**
     * Executes the complete purchase flow with Payment-led orchestration.
     */
    public Result execute(PurchaseIntent intent) {
        return execute(intent, Optional.empty());
    }

    public Result execute(PurchaseIntent intent, Optional<ControlledCheckout.PurchaseDispatchAuthorization> authorization) {
        if (intent == null) {
            return new Result(Outcome.INVALID, null, null, null, "Intent required");
        }

        try {
            var claim = claims.observe(intent).filter(candidate -> exactClaim(intent, candidate)).orElse(null);
            if (claim == null) return new Result(Outcome.CHECKOUT_NOT_READY, null, null, null, "Purchase claim unavailable");
            var snapshot = claim.snapshot();
            var checkout = new CheckoutState(snapshot.id(), snapshot.context().owner(), snapshot.context().cart(),
                    snapshot.cartRevision(), snapshot.quote(), CheckoutObservationPort.Status.READY,
                    snapshot.lines().stream().map(line -> new LineEvidence(line.item().product(), line.item().variant(),
                            line.item().quantity(), line.commercial().amount().multiply(BigDecimal.valueOf(line.item().quantity())),
                            line.commercial().productEvidence(), line.commercial().priceEvidence(), line.reservation())).toList());
            var terms = claim.intent().acknowledged();
            if (calculateTotal(checkout).compareTo(terms.payable()) != 0) {
                return new Result(Outcome.EVIDENCE_MISMATCH, null, null, null, "Commercial evidence conflicts");
            }
            var paymentResult = dispatchPayment(claim, authorization, paymentExecution, intent.providerId(), intent.correlation());

            return switch (paymentResult.outcome()) {
                case CONFIRMED, REPLAYED -> {
                    var payment = paymentResult.evidence();
                    if (payment != null && payment.isSuccessful() && payment.operationId().equals(claim.paymentOperation())
                            && payment.checkoutId().equals(intent.checkoutId()) && payment.amount().equals(terms.payable())
                            && payment.currency().equals(terms.currency())) {
                        yield proceedWithOrder(intent, checkout, claim, payment);
                    }
                    if (payment != null && payment.status() == PaymentExecutionPort.Status.DECLINED) {
                        yield new Result(Outcome.PAYMENT_DECLINED, intent.operationId(), payment, null, "Payment declined");
                    }
                    if (payment != null && payment.status() == PaymentExecutionPort.Status.FAILED) {
                        yield new Result(Outcome.PAYMENT_FAILED, intent.operationId(), payment, null, "Payment failed");
                    }
                    yield new Result(Outcome.UNAVAILABLE, intent.operationId(), payment, null, "Payment requires recovery");
                }
                case PENDING -> new Result(Outcome.PAYMENT_PENDING, null, paymentResult.evidence(), null,
                        "Payment pending provider confirmation");
                case DECLINED -> new Result(Outcome.PAYMENT_DECLINED, null, paymentResult.evidence(), null,
                        "Payment declined: " + paymentResult.failureCode());
                case FAILED -> new Result(Outcome.PAYMENT_FAILED, null, paymentResult.evidence(), null,
                        "Payment failed: " + paymentResult.failureCode());
                case PROVIDER_UNAVAILABLE -> new Result(Outcome.PROVIDER_UNAVAILABLE, null, null, null,
                        "Payment provider unavailable");
                case CHECKOUT_CONFLICT -> new Result(Outcome.EVIDENCE_MISMATCH, null, paymentResult.evidence(), null,
                        "Payment already exists for checkout");
                default -> new Result(Outcome.UNAVAILABLE, null, paymentResult.evidence(), null,
                        "Payment execution uncertain");
            };

        } catch (Exception e) {
            return new Result(Outcome.UNAVAILABLE, null, null, null, "Purchase outcome could not be verified");
        }
    }

    /**
     * Proceeds with Order creation after successful Payment.
     * Per 05-D04: Payment success is preserved even if Order/Inventory fails.
     */
    private Result proceedWithOrder(PurchaseIntent intent, CheckoutState checkout,
            ControlledCheckout.PurchaseClaim claim, PaymentExecutionPort.PaymentEvidence payment) {
        // 3. Create Order with Payment binding
        var lineIntents = new ArrayList<OrderCreationPort.LineIntent>();
        for (LineEvidence line : checkout.lines()) {
            lineIntents.add(new OrderCreationPort.LineIntent(
                    line.productReference(),
                    line.variantReference(),
                    line.quantity(),
                    line.amount().divide(BigDecimal.valueOf(line.quantity()), 2, java.math.RoundingMode.UNNECESSARY),
                    line.productEvidence(),
                    line.priceEvidence(),
                    line.reservationId()
            ));
        }

        var orderIntent = new OrderCreationPort.CreationIntent(
                claim.orderOperation(),
                intent.ownerId(),
                intent.checkoutId(),
                intent.cartId(),
                checkout.cartRevision(),
                checkout.quoteId(),
                lineIntents
        );

        var orderResult = orderCreation.create(orderIntent);

        if (orderResult.outcome() != OrderCreationPort.Outcome.CREATED &&
            orderResult.outcome() != OrderCreationPort.Outcome.REPLAYED) {
            // Payment succeeded but Order creation failed - requires recovery
            return new Result(Outcome.ORDER_CREATION_FAILED, null, payment, null,
                    "Order creation failed after successful Payment: " + orderResult.outcome());
        }

        OrderCreationPort.OrderEvidence order = orderResult.evidence();

        // Update Order with Payment binding
        if (order.isConfirmed()) {
            if (!payment.paymentId().equals(order.paymentId())) {
                return new Result(Outcome.EVIDENCE_MISMATCH, intent.operationId(), payment, null, "Order payment conflicts");
            }
            return new Result(Outcome.CONFIRMED, intent.operationId(), payment, order, null);
        }
        orderCreation.updateWithPayment(order.orderId(), payment.paymentId(),
                OrderCreationPort.Status.PAYMENT_CONFIRMED);

        // 4. Commit Inventory (atomic replacement of holds with commitments)
        var commitResult = inventoryCommitment.commit(order.orderId(), checkout);
        if (!commitResult.succeeded()) {
            // Payment and Order succeeded but Inventory commitment failed - requires recovery
            return new Result(Outcome.COMMITMENT_FAILED, order.orderId(), payment, order,
                    "Inventory commitment failed after successful Payment: " + commitResult.reason());
        }

        // 5. Confirm Order
        var confirmedOrder = orderCreation.confirmWithInventory(order.orderId(), clock.instant());

        return new Result(Outcome.CONFIRMED, confirmedOrder.orderId(), payment, confirmedOrder, null);
    }

    /** Routes initial dispatch and recovery through the same Checkout boundary. */
    public static PaymentExecutionPort.ExecutionResult dispatchPayment(ControlledCheckout.PurchaseClaim claim,
            Optional<ControlledCheckout.PurchaseDispatchAuthorization> authorization,
            PaymentExecutionPort payment, String provider, String correlation) {
        var original = claim.intent();
        var terms = original.acknowledged();
        var intent = new PaymentExecutionPort.ExecutionIntent(claim.paymentOperation(), original.context().owner(),
                original.checkout(), terms.payable(), terms.currency(), provider, correlation);
        if (authorization.isEmpty()) return payment.observe(intent);
        if (!authorization.orElseThrow().consume(claim)) {
            return new PaymentExecutionPort.ExecutionResult(PaymentExecutionPort.Outcome.CONFLICT, null, null, null);
        }
        return payment.execute(intent);
    }

    private static boolean exactClaim(PurchaseIntent request, ControlledCheckout.PurchaseClaim claim) {
        var recorded = claim.intent();
        return recorded.operation().equals(request.operationId())
                && recorded.checkout().equals(request.checkoutId())
                && recorded.context().owner().equals(request.ownerId())
                && recorded.context().cart().equals(request.cartId())
                && claim.snapshot().status() == ControlledCheckout.Status.READY;
    }

    private BigDecimal calculateTotal(CheckoutState checkout) {
        return checkout.lines().stream()
                .map(LineEvidence::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
