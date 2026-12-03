package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import java.util.Optional;


import com.enterprise.fashion.ecommerce.cart.adapter.out.PostgresControlledCart;
import com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Owner;
import com.enterprise.fashion.ecommerce.checkout.adapter.out.PostgresControlledCheckout;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.*;
import com.enterprise.fashion.ecommerce.inventory.adapter.out.persistence.PostgresReservationPersistenceAdapter;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery.Binding;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery.Request;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationRecoveryAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.ApprovalRequirement;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Currentness;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.RecoverStockReservation;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice.PriceState;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.CommercialFixture;
import com.enterprise.fashion.ecommerce.product.application.catalogue.ProductCatalogueQueryService;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductVariantId;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

final class CheckoutFixture {
    final ControlledCheckout checkout;

    CheckoutFixture(JdbcClient jdbc, PlatformTransactionManager manager, ObjectMapper json,
            ProductCatalogueQueryService products, CommercialFixture fixture) {
        this(jdbc, manager, json, products, fixture, java.util.function.UnaryOperator.identity());
    }

    CheckoutFixture(JdbcClient jdbc, PlatformTransactionManager manager, ObjectMapper json,
            ProductCatalogueQueryService products, CommercialFixture fixture,
            java.util.function.UnaryOperator<Inventory> decorate) {
        var tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var carts = new PostgresControlledCart(jdbc, tx);
        var repository = new PostgresControlledCheckout(jdbc, json);
        var reservations = new PostgresReservationPersistenceAdapter(jdbc);
        checkout = new ControlledCheckout(repository, new Observations() {
            @Override public Optional<Cart> cart(Context scope) {
                var snapshot = carts.read(new Owner(scope.owner()));
                if (snapshot == null || !scope.cart().equals(snapshot.cartId())) return Optional.empty();
                return Optional.of(new Cart(snapshot.revision(), snapshot.items().stream().map(item ->
                        new Item(item.subject().productId(), item.subject().variantId(), item.quantity())).toList()));
            }

            @Override public ControlledCheckout.CommercialObservation commercial(Item item) {
                var product = new ProductId(item.product());
                var variant = new ProductVariantId(item.variant());
                var before = products.checkoutEligibility(product, variant);
                if (before.isEmpty()) return new ControlledCheckout.CommercialObservation(null, ControlledCheckout.Reason.PRODUCT_INELIGIBLE);
                var price = fixture.pricing.observeCurrent(new Subject(item.product(), item.variant()));
                if (price.state() != PriceState.PRESENT || !before.equals(products.checkoutEligibility(product, variant))) {
                    return new ControlledCheckout.CommercialObservation(null, ControlledCheckout.Reason.EVIDENCE_UNAVAILABLE);
                }
                return new ControlledCheckout.CommercialObservation(
                        new Commercial(before.get(), price.price().revision(), price.price().money().amount()), null);
            }
        }, decorate.apply(new Inventory() {
            @Override public Hold reserve(Attempt attempt, Line line) {
                if (!authorized(attempt, line, Stage.PLANNED)) return unknown();
                var binding = binding(attempt, line);
                var resource = new Resource(new InventoryResourceReference(binding.productId(), binding.variantId()),
                        binding.location());
                var result = fixture.inventory.execute(new ReservationAuthority.Intent(binding.creationOperation(),
                        ReservationAuthority.Action.RESERVE, binding.reservation(), resource, binding.checkoutLine(),
                        binding.quantity(), binding.creationCorrelation()));
                return switch (result) {
                    case COMMITTED, REPLAYED -> new Hold(HoldState.COMMITTED, null);
                    case UNAVAILABLE, UNRESOLVED -> unknown();
                    default -> new Hold(HoldState.FAILED, null);
                };
            }

            @Override public Hold observe(Attempt attempt, Line line) {
                return recover(attempt, line, ControlledReservationRecovery.Action.OBSERVE);
            }

            @Override public Hold reconcileReserve(Attempt attempt, Line line) {
                return recover(attempt, line, ControlledReservationRecovery.Action.RECONCILE_RESERVE);
            }

            @Override public Hold release(Attempt attempt, Line line) {
                return recover(attempt, line, ControlledReservationRecovery.Action.RELEASE);
            }

            @Override public Hold reconcileRelease(Attempt attempt, Line line) {
                return recover(attempt, line, ControlledReservationRecovery.Action.RECONCILE_RELEASE);
            }

            private boolean authorized(Attempt attempt, Line line, Stage stage) {
                return repository.find(attempt.context(), attempt.id()).filter(saved ->
                        saved.revision() == attempt.revision() && !saved.terminal() && saved.lines().contains(line)
                        && line.stage() == stage).isPresent();
            }

            private Hold recover(Attempt attempt, Line line, ControlledReservationRecovery.Action action) {
                var stage = switch (action) {
                    case OBSERVE -> Stage.HELD;
                    case RECONCILE_RESERVE -> Stage.PLANNED;
                    case RECONCILE_RELEASE, RELEASE -> Stage.RELEASING;
                };
                if (!authorized(attempt, line, stage)) return unknown();
                boolean releasing = stage == Stage.RELEASING;
                var request = new Request(action, binding(attempt, line),
                        releasing ? line.releaseOperation() : null, releasing ? "checkout-release" : null);
                var recovery = new RecoverStockReservation(exact -> request.equals(exact)
                        ? new ReservationRecoveryAuthority.Grant(exact, attempt.context().owner(), Currentness.CURRENT,
                                "checkout-recovery", "fixture", "controlled-checkout", ApprovalRequirement.NOT_REQUIRED, null)
                        : null, reservations, ControlledProductPublicationIntegrationTest.bootstrapClock(fixture.time), tx);
                var current = recovery.execute(request);
                return switch (current.state()) {
                    case ACTIVE -> new Hold(HoldState.ACTIVE, current.expiresAt());
                    case COMMITTED -> new Hold(HoldState.COMMITTED, null);
                    case ABSENT -> new Hold(HoldState.ABSENT, null);
                    case EXPIRED -> new Hold(HoldState.EXPIRED, null);
                    case RELEASED -> new Hold(HoldState.RELEASED, null);
                    default -> unknown();
                };
            }
        }));
    }

    private static Binding binding(Attempt attempt, Line line) {
        return new Binding(line.reserveOperation(), line.reservation(), line.item().product(), line.item().variant(),
                CommercialFixture.LOCATION, attempt.id() + ":" + line.id(), line.item().quantity(), "checkout-reserve");
    }

    private static Hold unknown() { return new Hold(HoldState.UNKNOWN, null); }
}
