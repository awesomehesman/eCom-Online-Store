package com.enterprise.fashion.ecommerce.checkout.application;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.enterprise.fashion.ecommerce.inventory.adapter.out.purchase.InventoryCommitmentAdapter;
import com.enterprise.fashion.ecommerce.order.adapter.out.persistence.OrderJdbcAdapter;
import com.enterprise.fashion.ecommerce.order.adapter.out.purchase.OrderCreationAdapter;
import com.enterprise.fashion.ecommerce.order.application.port.out.OrderPersistencePort;
import com.enterprise.fashion.ecommerce.order.application.usecase.CreateOrder;
import com.enterprise.fashion.ecommerce.payment.adapter.out.persistence.PaymentJdbcAdapter;
import com.enterprise.fashion.ecommerce.payment.adapter.out.purchase.PaymentExecutionAdapter;
import com.enterprise.fashion.ecommerce.payment.adapter.out.synthetic.SyntheticPaymentAdapter;
import com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentPersistencePort;
import com.enterprise.fashion.ecommerce.payment.application.usecase.ExecutePayment;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.CheckoutObservationPort;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.CheckoutObservationPort.CheckoutState;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.CheckoutObservationPort.LineEvidence;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.CheckoutObservationPort.Status;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.InventoryCommitmentPort;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.OrderCreationPort;
import com.enterprise.fashion.ecommerce.checkout.application.port.out.PaymentExecutionPort;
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
 * PRODUCT-05B: Payment-led purchase orchestration exercising the complete
 * journey: READY Checkout → Payment → Order → Inventory Commitment → Confirmation.
 *
 * Per 05-D03: "Durable purchase authority precedes Payment execution. Validated
 * Payment success precedes Order creation. Exact Order-bound Inventory commitment
 * and independent Order-owned confirmation evidence precede confirmation."
 */
@Tag("integration")
@SpringBootTest
@Testcontainers
class PurchaseOrchestrationIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    private static final Instant NOW = Instant.parse("2026-01-15T10:00:00Z");

    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transactions;

    private PaymentPersistencePort paymentPersistence;
    private OrderPersistencePort orderPersistence;
    private SyntheticPaymentAdapter syntheticAdapter;
    private PurchaseOrchestration orchestration;
    private final Map<UUID, ControlledCheckout.PurchaseClaim> exactClaims = new java.util.HashMap<>();
    private TestCheckoutObservation testCheckoutObservation;
    private TestInventoryCommitment testInventoryCommitment;
    private final Clock clock = Clock.fixed(NOW, ZoneId.of("UTC"));

    @BeforeEach
    void setup() {
        var objectMapper = new ObjectMapper();
        paymentPersistence = new PaymentJdbcAdapter(jdbc, transactions, objectMapper);
        orderPersistence = new OrderJdbcAdapter(jdbc, transactions, objectMapper);
        syntheticAdapter = new SyntheticPaymentAdapter();
        syntheticAdapter.clearPendingPayments();
        syntheticAdapter.setFailAllExecutions(false);

        var executePayment = new ExecutePayment(
                paymentPersistence,
                Map.of(SyntheticPaymentAdapter.PROVIDER_ID, syntheticAdapter),
                clock,
                transactions,
                exact -> SyntheticPaymentAdapter.PROVIDER_ID.equals(exact.providerId())
        );

        var createOrder = new CreateOrder(orderPersistence, clock, transactions, intent ->
                paymentPersistence.findConfirmedByCheckout(intent.checkoutId())
                        .filter(payment -> payment.ownerId().equals(intent.ownerId())).isPresent());

        // Create port adapters that bridge domain to purchase-local types
        PaymentExecutionPort paymentExecutionPort = new PaymentExecutionAdapter(executePayment);
        OrderCreationPort orderCreationPort = new OrderCreationAdapter(createOrder, orderPersistence);

        testCheckoutObservation = new TestCheckoutObservation();
        testInventoryCommitment = new TestInventoryCommitment();

        orchestration = new PurchaseOrchestration(
                intent -> testCheckoutObservation.observe(intent.checkoutId(), intent.ownerId(), intent.cartId())
                        .filter(state -> state.status() == Status.READY)
                        .map(state -> exactClaims.computeIfAbsent(intent.operationId(), ignored -> testClaim(intent, state))),
                paymentExecutionPort,
                orderCreationPort,
                testInventoryCommitment,
                clock
        );
    }

    @Test
    void executeWithClaimButWithoutAuthorizationObservesAbsentAttempt() {
        var owner = UUID.randomUUID();
        var cart = UUID.randomUUID();
        var checkout = UUID.randomUUID();
        testCheckoutObservation.setReadyCheckout(checkout, owner, cart, 1, UUID.randomUUID(),
                List.of(new LineEvidence("PRODUCT-1", "VARIANT-1", 1, new BigDecimal("10.00"),
                        "product-evidence", "price-evidence", UUID.randomUUID())));
        var request = new PurchaseOrchestration.PurchaseIntent(UUID.randomUUID(), owner, cart, checkout,
                SyntheticPaymentAdapter.PROVIDER_ID, "success-test");
        var result = orchestration.execute(request);
        assertThat(result.outcome()).isEqualTo(PurchaseOrchestration.Outcome.UNAVAILABLE);
        assertThat(paymentPersistence.findByOperation(request.operationId())).isEmpty();
        assertThat(orderPersistence.findByCheckout(checkout)).isEmpty();
    }

    @Test
    void successfulPurchaseFlowWithPaymentLeadingOrderCreation() {
        // Given: READY checkout with acknowledged commercial evidence
        UUID ownerId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID checkoutId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();

        var lines = List.of(
                createLineEvidence("PROD-001", "VAR-A", 2, new BigDecimal("300.00")),
                createLineEvidence("PROD-002", "VAR-B", 1, new BigDecimal("250.00"))
        );

        testCheckoutObservation.setReadyCheckout(checkoutId, ownerId, cartId, 5L, quoteId, lines);

        var intent = new PurchaseOrchestration.PurchaseIntent(
                UUID.randomUUID(),
                ownerId,
                cartId,
                checkoutId,
                SyntheticPaymentAdapter.PROVIDER_ID,
                "success-test"
        );

        // When: Execute purchase
        var result = initiate(intent);

        // Then: Purchase confirmed
        assertThat(result.outcome())
                .describedAs("Expected CONFIRMED but got %s: %s", result.outcome(), result.failureReason())
                .isEqualTo(PurchaseOrchestration.Outcome.CONFIRMED);
        assertThat(result.purchaseId()).isNotNull();
        assertThat(result.payment()).isNotNull();
        assertThat(result.payment().status()).isEqualTo(PaymentExecutionPort.Status.CONFIRMED);
        assertThat(result.order()).isNotNull();
        assertThat(result.order().status()).isEqualTo(OrderCreationPort.Status.CONFIRMED);

        // And: Order has correct total (sum of line amounts)
        assertThat(result.order().totalAmount()).isEqualByComparingTo("550.00");
        assertThat(result.order().lines()).hasSize(2);

        // And: Inventory committed
        assertThat(testInventoryCommitment.wasCommitCalled()).isTrue();
    }

    @Test
    void paymentDeclineDoesNotCreateOrder() {
        // Given: READY checkout
        UUID ownerId = UUID.randomUUID();
        UUID checkoutId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();

        testCheckoutObservation.setReadyCheckout(checkoutId, ownerId, cartId, 1L, UUID.randomUUID(),
                List.of(createLineEvidence("PROD-001", "VAR-A", 1, new BigDecimal("100.00"))));

        var intent = new PurchaseOrchestration.PurchaseIntent(
                UUID.randomUUID(),
                ownerId,
                cartId,
                checkoutId,
                SyntheticPaymentAdapter.PROVIDER_ID,
                "decline-funds-test"
        );

        // When: Execute purchase with decline
        var result = initiate(intent);

        // Then: Payment declined, no order
        assertThat(result.outcome()).isEqualTo(PurchaseOrchestration.Outcome.PAYMENT_DECLINED);
        assertThat(result.payment()).isNotNull();
        assertThat(result.payment().status()).isEqualTo(PaymentExecutionPort.Status.DECLINED);
        assertThat(result.order()).isNull();

        // And: Inventory not committed
        assertThat(testInventoryCommitment.wasCommitCalled()).isFalse();
    }

    @Test
    void paymentSuccessWithOrderCreationFailureRequiresRecovery() {
        // Given: READY checkout
        UUID checkoutId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();

        testCheckoutObservation.setReadyCheckout(checkoutId, ownerId, cartId, 1L, UUID.randomUUID(),
                List.of(createLineEvidence("PROD-001", "VAR-A", 1, new BigDecimal("100.00"))));

        // And: Order creation will fail (simulate by pre-creating order for checkout)
        preCreateOrderForCheckout(checkoutId, ownerId);

        var intent = new PurchaseOrchestration.PurchaseIntent(
                UUID.randomUUID(),
                ownerId,
                cartId,
                checkoutId,
                SyntheticPaymentAdapter.PROVIDER_ID,
                "success-test"
        );

        // When: Execute purchase
        var result = initiate(intent);

        // Then: Requires recovery - Payment succeeded but Order failed
        assertThat(result.outcome()).isEqualTo(PurchaseOrchestration.Outcome.ORDER_CREATION_FAILED);
        assertThat(result.requiresRecovery()).isTrue();
        assertThat(result.payment()).isNotNull();
        assertThat(result.payment().status()).isEqualTo(PaymentExecutionPort.Status.CONFIRMED);

        // Per 05-D04: "Successful Payment followed by Order or Inventory failure preserves
        // purchase and Payment evidence, withholds confirmation and blocks replacement."
    }

    @Test
    void paymentSuccessWithCommitmentFailureRequiresRecovery() {
        // Given: READY checkout
        UUID checkoutId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();

        testCheckoutObservation.setReadyCheckout(checkoutId, ownerId, cartId, 1L, UUID.randomUUID(),
                List.of(createLineEvidence("PROD-001", "VAR-A", 1, new BigDecimal("100.00"))));

        // And: Inventory commitment will fail
        testInventoryCommitment.setShouldFail(true, "Reservation expired");

        var intent = new PurchaseOrchestration.PurchaseIntent(
                UUID.randomUUID(),
                ownerId,
                cartId,
                checkoutId,
                SyntheticPaymentAdapter.PROVIDER_ID,
                "success-test"
        );

        // When: Execute purchase
        var result = initiate(intent);

        // Then: Requires recovery - Payment and Order succeeded but commitment failed
        assertThat(result.outcome()).isEqualTo(PurchaseOrchestration.Outcome.COMMITMENT_FAILED);
        assertThat(result.requiresRecovery()).isTrue();
        assertThat(result.payment().status()).isEqualTo(PaymentExecutionPort.Status.CONFIRMED);
        assertThat(result.order()).isNotNull();

        // Per 05-D04: Payment evidence preserved, confirmation withheld
    }

    @Test
    void checkoutNotReadyIsRejected() {
        // Given: Checkout that is not READY
        UUID checkoutId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        testCheckoutObservation.setCheckoutStatus(checkoutId, ownerId, cartId, Status.ACKNOWLEDGEMENT_REQUIRED);

        var intent = new PurchaseOrchestration.PurchaseIntent(
                UUID.randomUUID(),
                ownerId,
                cartId,
                checkoutId,
                SyntheticPaymentAdapter.PROVIDER_ID,
                "success-test"
        );

        // When: Execute purchase
        var result = initiate(intent);

        // Then: Rejected - checkout not ready
        assertThat(result.outcome()).isEqualTo(PurchaseOrchestration.Outcome.CHECKOUT_NOT_READY);
        assertThat(result.payment()).isNull();
        assertThat(result.order()).isNull();
    }

    @Test
    void pendingPaymentAwaitsResolution() {
        // Given: READY checkout
        UUID checkoutId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();

        testCheckoutObservation.setReadyCheckout(checkoutId, ownerId, cartId, 1L, UUID.randomUUID(),
                List.of(createLineEvidence("PROD-001", "VAR-A", 1, new BigDecimal("100.00"))));

        var intent = new PurchaseOrchestration.PurchaseIntent(
                UUID.randomUUID(),
                ownerId,
                cartId,
                checkoutId,
                SyntheticPaymentAdapter.PROVIDER_ID,
                "pending-test"
        );

        // When: Execute purchase with pending payment
        var result = initiate(intent);

        // Then: Payment pending, no order yet
        assertThat(result.outcome()).isEqualTo(PurchaseOrchestration.Outcome.PAYMENT_PENDING);
        assertThat(result.isPending()).isTrue();
        assertThat(result.payment()).isNotNull();
        assertThat(result.payment().status()).isEqualTo(PaymentExecutionPort.Status.PENDING);
        assertThat(result.order()).isNull();
    }

    private LineEvidence createLineEvidence(String product, String variant, int quantity, BigDecimal amount) {
        return new LineEvidence(
                product,
                variant,
                quantity,
                amount,
                "product-evidence-" + product,
                "price-evidence-" + product,
                UUID.randomUUID()
        );
    }

    private PurchaseOrchestration.Result initiate(PurchaseOrchestration.PurchaseIntent intent) {
        var state = testCheckoutObservation.observe(intent.checkoutId(), intent.ownerId(), intent.cartId())
                .filter(observed -> observed.status() == Status.READY);
        if (state.isEmpty()) return orchestration.execute(intent);
        var claim = exactClaims.computeIfAbsent(intent.operationId(), ignored -> testClaim(intent, state.orElseThrow()));
        var store = org.mockito.Mockito.mock(ControlledCheckout.Store.class);
        var observations = org.mockito.Mockito.mock(ControlledCheckout.Observations.class);
        var inventory = org.mockito.Mockito.mock(ControlledCheckout.Inventory.class);
        var attempt = claim.snapshot();
        org.mockito.Mockito.when(store.claim(attempt.context(), attempt.id())).thenReturn(java.util.Optional.of(claim));
        org.mockito.Mockito.when(store.find(attempt.context(), attempt.id())).thenReturn(java.util.Optional.of(attempt));
        org.mockito.Mockito.when(store.startDispatch(claim)).thenReturn(true);
        org.mockito.Mockito.when(observations.cart(attempt.context())).thenReturn(java.util.Optional.of(
                new ControlledCheckout.Cart(attempt.cartRevision(), attempt.lines().stream().map(ControlledCheckout.Line::item).toList())));
        for (var line : attempt.lines()) {
            org.mockito.Mockito.when(observations.commercial(line.item()))
                    .thenReturn(new ControlledCheckout.CommercialObservation(line.commercial(), null));
            org.mockito.Mockito.when(inventory.observe(attempt, line))
                    .thenReturn(new ControlledCheckout.Hold(ControlledCheckout.HoldState.ACTIVE, NOW.plusSeconds(60)));
        }
        var checkout = new ControlledCheckout(store, observations, inventory);
        return orchestration.execute(intent, checkout.authorizePurchaseDispatch(
                claim, claim.intent()::equals, ignored -> claim.intent().acknowledged()));
    }

    private static ControlledCheckout.PurchaseClaim testClaim(PurchaseOrchestration.PurchaseIntent request,
            CheckoutState state) {
        var scope = new ControlledCheckout.Context(state.ownerId(), state.cartId());
        var lines = state.lines().stream().map(line -> new ControlledCheckout.Line(UUID.randomUUID(),
                new ControlledCheckout.Item(line.productReference(), line.variantReference(), line.quantity()),
                line.reservationId(), UUID.randomUUID(), UUID.randomUUID(), ControlledCheckout.Stage.HELD,
                new ControlledCheckout.Commercial(line.productEvidence(), line.priceEvidence(),
                        line.amount().divide(BigDecimal.valueOf(line.quantity()), 2, java.math.RoundingMode.UNNECESSARY))))
                .toList();
        var terms = new ControlledCheckout.FinalTerms("CONTROLLED-COMMERCIAL-V1", "ZAR",
                state.lines().stream().map(LineEvidence::amount).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2),
                "synthetic-claim-for-orchestration-test");
        var intent = new ControlledCheckout.PurchaseIntent(scope, state.checkoutId(), 0, request.operationId(), terms);
        var snapshot = new ControlledCheckout.Attempt(state.checkoutId(), scope, UUID.randomUUID(), state.cartRevision(),
                0, ControlledCheckout.Status.READY, state.quoteId(), null, lines);
        return new ControlledCheckout.PurchaseClaim(intent, snapshot, request.operationId(), UUID.randomUUID(),
                lines.stream().map(ignored -> UUID.randomUUID()).toList());
    }

    private void preCreateOrderForCheckout(UUID checkoutId, UUID ownerId) {
        // Use direct JDBC to insert a conflicting order for the checkout
        // Note: Table is "order".purchase_order with order_line separate
        UUID orderId = UUID.randomUUID();
        UUID reservationId = UUID.randomUUID();

        jdbc.sql("""
            INSERT INTO "order".purchase_order (order_id, owner_id, checkout_id, cart_id, cart_revision,
                               commercial_quote_id, status, total_amount, currency, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """)
                .param(orderId)
                .param(ownerId)
                .param(checkoutId)
                .param(UUID.randomUUID())
                .param(1L)
                .param(UUID.randomUUID())
                .param("CREATED")
                .param(new BigDecimal("100.00"))
                .param("ZAR")
                .param(java.sql.Timestamp.from(NOW))
                .update();

        jdbc.sql("""
            INSERT INTO "order".order_line (order_id, line_number, product_reference, variant_reference,
                               quantity, unit_price, line_amount, product_evidence, price_evidence, reservation_id)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """)
                .param(orderId)
                .param(1)
                .param("PROD-001")
                .param("VAR-A")
                .param(1)
                .param(new BigDecimal("100.00"))
                .param(new BigDecimal("100.00"))
                .param("prod-ev")
                .param("price-ev")
                .param(reservationId)
                .update();
    }

    /**
     * Test double for CheckoutObservationPort.
     */
    private static class TestCheckoutObservation implements CheckoutObservationPort {
        private final Map<UUID, CheckoutState> checkouts = new ConcurrentHashMap<>();

        void setReadyCheckout(UUID checkoutId, UUID ownerId, UUID cartId, long cartRevision, UUID quoteId, List<LineEvidence> lines) {
            checkouts.put(checkoutId, new CheckoutState(checkoutId, ownerId, cartId,
                    cartRevision, quoteId, Status.READY, lines));
        }

        void setCheckoutStatus(UUID checkoutId, UUID ownerId, UUID cartId, Status status) {
            checkouts.put(checkoutId, new CheckoutState(checkoutId, ownerId, cartId,
                    1L, null, status, List.of()));
        }

        @Override
        public Optional<CheckoutState> observe(UUID checkoutId, UUID ownerId, UUID cartId) {
            var state = checkouts.get(checkoutId);
            if (state != null && state.ownerId().equals(ownerId) && state.cartId().equals(cartId)) {
                return Optional.of(state);
            }
            return Optional.empty();
        }
    }

    /**
     * Test double for InventoryCommitmentPort.
     */
    private static class TestInventoryCommitment implements InventoryCommitmentPort {
        private boolean shouldFail = false;
        private String failureReason = null;
        private boolean commitCalled = false;

        void setShouldFail(boolean fail, String reason) {
            this.shouldFail = fail;
            this.failureReason = reason;
        }

        boolean wasCommitCalled() {
            return commitCalled;
        }

        @Override
        public CommitResult commit(UUID orderId, CheckoutState checkout) {
            commitCalled = true;
            if (shouldFail) {
                return CommitResult.failure(failureReason);
            }
            return CommitResult.success();
        }
    }
}
