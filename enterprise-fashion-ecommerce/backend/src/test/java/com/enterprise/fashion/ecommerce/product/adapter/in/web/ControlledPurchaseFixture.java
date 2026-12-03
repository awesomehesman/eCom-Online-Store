package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Attempt;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Context;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.FinalTerms;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.PurchaseClaim;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.PurchaseIntent;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.PurchaseDispatchAuthorization;
import com.enterprise.fashion.ecommerce.checkout.application.PurchaseOrchestration;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.PaymentExecutionPort.PaymentEvidence;
import com.enterprise.fashion.ecommerce.payment.adapter.out.purchase.PaymentExecutionAdapter;
import com.enterprise.fashion.ecommerce.inventory.adapter.out.persistence.PostgresReservationPersistenceAdapter;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Action;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Binding;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Outcome;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Request;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.ManageInventoryCommitments;
import com.enterprise.fashion.ecommerce.order.adapter.out.persistence.OrderJdbcAdapter;
import com.enterprise.fashion.ecommerce.order.application.usecase.ConfirmOrder;
import com.enterprise.fashion.ecommerce.order.application.usecase.CreateOrder;
import com.enterprise.fashion.ecommerce.order.domain.model.Order;
import com.enterprise.fashion.ecommerce.payment.adapter.out.persistence.PaymentJdbcAdapter;
import com.enterprise.fashion.ecommerce.payment.adapter.out.synthetic.DurableSyntheticPaymentAdapter;
import com.enterprise.fashion.ecommerce.payment.application.usecase.ExecutePayment;
import com.enterprise.fashion.ecommerce.payment.domain.model.Payment;
import com.enterprise.fashion.ecommerce.pricing.application.api.ControlledFinalPrice;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice.PriceState;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.CommercialFixture;
import com.enterprise.fashion.ecommerce.product.application.catalogue.ProductCatalogueQueryService;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductVariantId;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Composition for the isolated, explicitly provisioned demo runtime. */
final class ControlledPurchaseFixture {
    record Review(String evidence, String amount, String currency) {}
    record Result(String outcome, UUID orderId, String amount, String currency) {}

    interface RecoveryProbe {
        default void afterPayment(PurchaseClaim claim) {}
        default boolean beforeConversion(Binding binding) { return true; }
        default boolean acknowledgeConversion(Binding binding) { return true; }
    }

    private final RecoveryProbe probe;
    private final ControlledCheckout checkout;
    private final ControlledFinalPrice pricing;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final PaymentJdbcAdapter payments;
    private final OrderJdbcAdapter orders;
    private final PostgresReservationPersistenceAdapter reservations;
    private final DurableSyntheticPaymentAdapter synthetic;

    ControlledPurchaseFixture(ControlledCheckout checkout, JdbcClient jdbc, PlatformTransactionManager manager,
            ObjectMapper json, ProductCatalogueQueryService catalogue, CommercialFixture fixture) {
        this(checkout, jdbc, manager, json, catalogue, fixture, browserScenario(), browserProbe(fixture));
    }

    private static DurableSyntheticPaymentAdapter.Scenario browserScenario() {
        return switch (System.getenv().getOrDefault("COMMERCIAL_PURCHASE_SCENARIO", "SUCCESS")) {
            case "SUCCESS", "POST_PAYMENT_EXPIRED" -> DurableSyntheticPaymentAdapter.Scenario.SUCCESS;
            case "DECLINE" -> DurableSyntheticPaymentAdapter.Scenario.DECLINE;
            case "PENDING" -> DurableSyntheticPaymentAdapter.Scenario.PENDING;
            default -> throw new IllegalArgumentException("Unsupported isolated purchase scenario");
        };
    }

    private static RecoveryProbe browserProbe(CommercialFixture fixture) {
        return new RecoveryProbe() {
            @Override public void afterPayment(PurchaseClaim claim) {
                if ("POST_PAYMENT_EXPIRED".equals(System.getenv("COMMERCIAL_PURCHASE_SCENARIO"))) {
                    fixture.time.set(CommercialFixture.START.plus(CommercialFixture.HOLD));
                }
            }
        };
    }

    ControlledPurchaseFixture(ControlledCheckout checkout, JdbcClient jdbc, PlatformTransactionManager manager,
            ObjectMapper json, ProductCatalogueQueryService catalogue, CommercialFixture fixture,
            DurableSyntheticPaymentAdapter.Scenario scenario, RecoveryProbe probe) {
        this.probe = probe;
        this.checkout = checkout;
        this.json = json;
        clock = ControlledProductPublicationIntegrationTest.bootstrapClock(fixture.time);
        transactions = new TransactionTemplate(manager);
        payments = new PaymentJdbcAdapter(jdbc, transactions, json);
        orders = new OrderJdbcAdapter(jdbc, transactions, json);
        reservations = new PostgresReservationPersistenceAdapter(jdbc);
        synthetic = new DurableSyntheticPaymentAdapter(jdbc, transactions, scenario);
        pricing = new ControlledFinalPrice(subject -> {
            var product = new ProductId(subject.product());
            var variant = new ProductVariantId(subject.variant());
            var before = catalogue.checkoutEligibility(product, variant);
            var price = fixture.pricing.observeCurrent(new Subject(subject.product(), subject.variant()));
            return before.isPresent() && price.state() == PriceState.PRESENT
                    && before.equals(catalogue.checkoutEligibility(product, variant))
                    ? new ControlledFinalPrice.CurrentBasePrice(subject, before.orElseThrow(), price.price().revision(),
                            price.price().money().amount()) : null;
        });
    }

    synchronized Review review(Context scope, UUID checkoutId, long revision) {
        var terms = terms(attempt(scope, checkoutId, revision));
        return new Review(fingerprint(terms.evidence()), terms.payable().toPlainString(), terms.currency());
    }

    synchronized Result submit(Context scope, UUID checkoutId, long revision, UUID operation, String acknowledged) {
        var existing = checkout.observePurchase(scope, checkoutId, operation);
        if (existing.isPresent()) {
            var claim = existing.orElseThrow();
            if (revision != claim.intent().revision() || !acknowledged.equals(fingerprint(claim.intent().acknowledged().evidence()))) {
                throw new ControlledCheckout.Conflict();
            }
            return complete(claim, Optional.empty());
        }
        var claim = claimForDispatch(scope, checkoutId, revision, operation, acknowledged);
        return complete(claim, authorize(claim));
    }

    synchronized Result observe(Context scope, UUID checkoutId, UUID operation) {
        return complete(checkout.observePurchase(scope, checkoutId, operation).orElseThrow(ControlledCheckout.Absent::new), Optional.empty());
    }

    PurchaseClaim claimForDispatch(Context scope, UUID checkoutId, long revision, UUID operation, String acknowledged) {
        var terms = terms(attempt(scope, checkoutId, revision));
        if (!acknowledged.equals(fingerprint(terms.evidence()))) throw new ControlledCheckout.Conflict();
        var intent = new PurchaseIntent(scope, checkoutId, revision, operation, terms);
        return checkout.claim(intent, intent::equals, this::terms);
    }

    Optional<PurchaseDispatchAuthorization> authorize(PurchaseClaim claim) {
        return checkout.authorizePurchaseDispatch(claim, claim.intent()::equals, this::terms);
    }

    int providerInvocations() { return synthetic.executionInvocations(); }

    private Attempt attempt(Context scope, UUID checkoutId, long revision) {
        var attempt = checkout.inspect(scope, checkoutId);
        if (attempt.status() != ControlledCheckout.Status.READY || attempt.revision() != revision) {
            throw new ControlledCheckout.Conflict();
        }
        return attempt;
    }

    private FinalTerms terms(Attempt attempt) {
        var items = attempt.lines().stream().map(line -> new ControlledFinalPrice.Item(
                new ControlledFinalPrice.Subject(line.item().product(), line.item().variant()), line.item().quantity())).toList();
        var quote = pricing.calculate(items, new ControlledFinalPrice.Delivery(true, "isolated-delivery-v1"));
        try {
            return new FinalTerms(quote.policy(), quote.currency(), quote.payable(), json.writeValueAsString(quote));
        } catch (JsonProcessingException e) {
            throw new ControlledCheckout.Conflict();
        }
    }

    Result complete(PurchaseClaim claim, Optional<PurchaseDispatchAuthorization> authorization) {
        var intent = claim.intent();
        var terms = intent.acknowledged();
        var request = paymentIntent(claim);
        var useCase = paymentOwner(request);
        var result = PurchaseOrchestration.dispatchPayment(claim, authorization, new PaymentExecutionAdapter(useCase),
                request.providerId(), request.correlation());
        var payment = result.evidence();
        if (payment == null || !payment.operationId().equals(claim.paymentOperation()) || !payment.amount().equals(terms.payable())
                || !payment.checkoutId().equals(intent.checkout()) || !payment.currency().equals(terms.currency())) {
            return outcome("UNCERTAIN", null, terms);
        }
        return switch (payment.status()) {
            case DECLINED -> outcome("DECLINED", null, terms);
            case FAILED -> outcome("FAILED", null, terms);
            case PENDING -> outcome("PENDING", null, terms);
            case CONFIRMED -> {
                probe.afterPayment(claim);
                yield completeOrder(claim, payment, useCase, request);
            }
            default -> outcome("UNCERTAIN", null, terms);
        };
    }

    ExecutePayment.EvidenceDisposition acceptProviderEvidence(Context scope, UUID checkoutId, UUID originalOperation,
            ExecutePayment.ProviderEvidence evidence) {
        var claim = checkout.observePurchase(scope, checkoutId, originalOperation).orElseThrow(ControlledCheckout.Absent::new);
        var request = paymentIntent(claim);
        return paymentOwner(request).acceptProviderEvidence(request, evidence, evidence::equals);
    }

    boolean confirmPendingProviderEffect(Context scope, UUID checkoutId, UUID originalOperation) {
        var claim = checkout.observePurchase(scope, checkoutId, originalOperation).orElseThrow(ControlledCheckout.Absent::new);
        var payment = payments.findByOperation(claim.paymentOperation()).orElseThrow();
        return synthetic.confirmPending(new com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentProviderPort.ExecutionRequest(
                payment.paymentId(), payment.operationId(), payment.checkoutId(), payment.amount(), payment.currency(), "controlled-purchase"));
    }

    private ExecutePayment.Intent paymentIntent(PurchaseClaim claim) {
        var intent = claim.intent();
        return new ExecutePayment.Intent(claim.paymentOperation(), intent.context().owner(), intent.checkout(),
                intent.acknowledged().payable(), intent.acknowledged().currency(), synthetic.providerId(), "controlled-purchase");
    }

    private ExecutePayment paymentOwner(ExecutePayment.Intent request) {
        return new ExecutePayment(payments, Map.of(synthetic.providerId(), synthetic), clock, transactions, request::equals);
    }

    private Result completeOrder(PurchaseClaim claim, PaymentEvidence payment, ExecutePayment paymentOwner,
            ExecutePayment.Intent paymentIntent) {
        var terms = claim.intent().acknowledged();
        var snapshot = claim.snapshot();
        ControlledFinalPrice.Quote quote;
        try {
            quote = json.readValue(terms.evidence(), ControlledFinalPrice.Quote.class);
        } catch (JsonProcessingException invalid) {
            return outcome("UNCERTAIN", null, terms);
        }
        var lines = new java.util.ArrayList<CreateOrder.LineIntent>();
        for (int i = 0; i < snapshot.lines().size(); i++) {
            var held = snapshot.lines().get(i);
            var priced = quote.lines().get(i);
            if (!held.item().product().equals(priced.subject().product()) || !held.item().variant().equals(priced.subject().variant())
                    || held.item().quantity() != priced.quantity()) return outcome("UNCERTAIN", null, terms);
            lines.add(new CreateOrder.LineIntent(priced.subject().product(), priced.subject().variant(), priced.quantity(),
                    priced.unitPrice(), priced.productEvidence(), priced.priceEvidence(), held.reservation()));
        }
        var proposed = new CreateOrder.Intent(claim.orderOperation(), snapshot.context().owner(), snapshot.id(),
                snapshot.context().cart(), snapshot.cartRevision(), snapshot.quote(), lines);
        var result = new CreateOrder(orders, clock, transactions, exact -> proposed.equals(exact)
                && observedPayment(paymentOwner, paymentIntent, payment.paymentId()).isPresent()).execute(proposed);
        var order = result.order();
        if (order == null || !terms.payable().equals(order.totalAmount())) return outcome("UNCERTAIN", null, terms);
        if (order.status() == Order.Status.CONFIRMED && payment.paymentId().equals(order.paymentId())) {
            return outcome("CONFIRMED", order.orderId(), terms);
        }
        return commitAndConfirm(claim, order, payment, paymentOwner, paymentIntent);
    }

    private Result commitAndConfirm(PurchaseClaim claim, Order order, PaymentEvidence payment, ExecutePayment paymentOwner,
            ExecutePayment.Intent paymentIntent) {
        var snapshot = claim.snapshot();
        var terms = claim.intent().acknowledged();
        var bindings = new java.util.LinkedHashMap<UUID, Binding>();
        for (int i = 0; i < snapshot.lines().size(); i++) {
            var held = snapshot.lines().get(i);
            var item = order.lines().get(i);
            UUID operation = claim.commitmentOperations().get(i);
            var previous = new ControlledReservationRecovery.Binding(held.reserveOperation(), held.reservation(),
                    held.item().product(), held.item().variant(), CommercialFixture.LOCATION,
                    snapshot.id() + ":" + held.id(), held.item().quantity(), "checkout-reserve");
            bindings.put(operation, new Binding(operation, previous, order.orderId(),
                    reference(order.orderId(), "line-" + item.lineNumber())));
        }
        var inventory = new ManageInventoryCommitments(reservations, transactions, clock, request ->
                request.action() != Action.RELEASE && request.binding().equals(bindings.get(request.binding().conversionOperation()))
                        ? new ManageInventoryCommitments.Grant(request, snapshot.context().owner(), "controlled-purchase") : null);
        for (Binding binding : bindings.values()) {
            var observed = inventory.execute(new Request(Action.OBSERVE, binding, null));
            if (observed == Outcome.ABSENT) {
                if (observedPayment(paymentOwner, paymentIntent, payment.paymentId()).isEmpty()
                        || !probe.beforeConversion(binding)) return outcome("UNCERTAIN", null, terms);
                observed = inventory.execute(new Request(Action.CONVERT, binding, null));
                if (!probe.acknowledgeConversion(binding)) return outcome("UNCERTAIN", null, terms);
            }
            if (observed != Outcome.OUTSTANDING) return outcome("UNCERTAIN", null, terms);
        }
        var intent = new ConfirmOrder.Request(reference(claim.orderOperation(), "confirm"), order.orderId(),
                order.ownerId(), payment.paymentId(), claim.commitmentOperations());
        var confirmed = new ConfirmOrder(new ConfirmOrder.Evidence() {
            @Override public boolean permits(ConfirmOrder.Request request) { return intent.equals(request); }
            @Override public Optional<ConfirmOrder.PaymentProof> payment(UUID id) {
                return observedPayment(paymentOwner, paymentIntent, id).map(found -> new ConfirmOrder.PaymentProof(found.paymentId(), found.checkoutId(),
                                found.amount(), found.currency(), found.status() == Payment.Status.CONFIRMED));
            }
            @Override public Optional<ConfirmOrder.CommitmentProof> commitment(UUID operation) {
                var binding = bindings.get(operation);
                if (binding == null || inventory.execute(new Request(Action.OBSERVE, binding, null)) != Outcome.OUTSTANDING) {
                    return Optional.empty();
                }
                var original = binding.original();
                return Optional.of(new ConfirmOrder.CommitmentProof(binding.order(),
                        claim.commitmentOperations().indexOf(operation) + 1, original.reservation(), operation,
                        original.productId(), original.variantId(), Math.toIntExact(original.quantity()), true));
            }
        }, orders, transactions, clock).execute(intent);
        return confirmed.map(value -> outcome("CONFIRMED", value.orderId(), terms)).orElseGet(() -> outcome("UNCERTAIN", null, terms));
    }

    private static Optional<Payment> observedPayment(ExecutePayment owner, ExecutePayment.Intent intent, UUID paymentId) {
        var result = owner.observe(intent);
        return Optional.ofNullable(result.payment()).filter(found -> found.paymentId().equals(paymentId)
                && found.status() == Payment.Status.CONFIRMED && found.operationId().equals(intent.operationId())
                && found.checkoutId().equals(intent.checkoutId()) && found.ownerId().equals(intent.ownerId())
                && found.amount().equals(intent.amount()) && found.currency().equals(intent.currency()));
    }

    private static Result outcome(String outcome, UUID order, FinalTerms terms) {
        return new Result(outcome, order, terms.payable().toPlainString(), terms.currency());
    }

    private static UUID reference(UUID namespace, String local) {
        return UUID.nameUUIDFromBytes((namespace + ":" + local).getBytes(StandardCharsets.UTF_8));
    }

    private static String fingerprint(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
