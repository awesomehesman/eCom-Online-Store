package com.enterprise.fashion.ecommerce.order.adapter.out.persistence;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.order.application.port.out.OrderPersistencePort;
import com.enterprise.fashion.ecommerce.order.domain.model.Order;
import com.enterprise.fashion.ecommerce.order.domain.model.OrderLine;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PRODUCT-05A: Order persistence foundations with immutable purchase snapshots,
 * exact commercial evidence binding, and idempotent operations.
 */
@Tag("integration")
@SpringBootTest
@Testcontainers
class OrderPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    private static final Instant NOW = Instant.parse("2026-01-15T10:00:00Z");

    @Autowired JdbcClient jdbc;
    @Autowired TransactionTemplate transactions;

    private OrderPersistencePort persistence;
    private final Clock clock = Clock.fixed(NOW, ZoneId.of("UTC"));

    @BeforeEach
    void setup() {
        persistence = new OrderJdbcAdapter(jdbc, transactions, new ObjectMapper());
    }

    @Test
    void createAndRetrieveOrderWithImmutableEvidence() {
        // Given: Order with two lines of exact commercial evidence
        UUID orderId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID checkoutId = UUID.randomUUID();
        UUID cartId = UUID.randomUUID();
        UUID quoteId = UUID.randomUUID();

        var lines = List.of(
                new OrderLine(1, "PROD-001", "VAR-A", 2,
                        new BigDecimal("150.00"), new BigDecimal("300.00"),
                        "product-evidence-1", "price-evidence-1", UUID.randomUUID(), null),
                new OrderLine(2, "PROD-002", "VAR-B", 1,
                        new BigDecimal("250.00"), new BigDecimal("250.00"),
                        "product-evidence-2", "price-evidence-2", UUID.randomUUID(), null)
        );

        var order = new Order(orderId, ownerId, checkoutId, cartId, 5L, quoteId,
                null, Order.Status.CREATED, new BigDecimal("550.00"), "ZAR", NOW, null, null, lines);

        // When: Create order
        boolean created = persistence.create(order);

        // Then: Order persisted with exact evidence
        assertThat(created).isTrue();

        var retrieved = persistence.findById(orderId);
        assertThat(retrieved).isPresent();
        assertThat(retrieved.get().orderId()).isEqualTo(orderId);
        assertThat(retrieved.get().ownerId()).isEqualTo(ownerId);
        assertThat(retrieved.get().checkoutId()).isEqualTo(checkoutId);
        assertThat(retrieved.get().totalAmount()).isEqualByComparingTo("550.00");
        assertThat(retrieved.get().lines()).hasSize(2);
        assertThat(retrieved.get().lines().get(0).productEvidence()).isEqualTo("product-evidence-1");
        assertThat(retrieved.get().lines().get(0).priceEvidence()).isEqualTo("price-evidence-1");
    }

    @Test
    void duplicateCheckoutOrderConflicts() {
        // Given: Existing order for checkout
        UUID checkoutId = UUID.randomUUID();
        var firstOrder = createTestOrder(UUID.randomUUID(), checkoutId);
        assertThat(persistence.create(firstOrder)).isTrue();

        // When: Attempt to create another order for same checkout
        var secondOrder = createTestOrder(UUID.randomUUID(), checkoutId);
        boolean created = persistence.create(secondOrder);

        // Then: Conflict - returns false
        assertThat(created).isFalse();

        // And: Original order preserved
        var byCheckout = persistence.findByCheckout(checkoutId);
        assertThat(byCheckout).isPresent();
        assertThat(byCheckout.get().orderId()).isEqualTo(firstOrder.orderId());
    }

    @Test
    void orderStatusProgressionToConfirmation() {
        // Given: Created order
        var order = createTestOrder(UUID.randomUUID(), UUID.randomUUID());
        persistence.create(order);

        // When: Progress through states
        var withPayment = order.withPaymentId(UUID.randomUUID())
                .withStatus(Order.Status.PAYMENT_CONFIRMED);
        persistence.update(withPayment);

        var committed = withPayment.withStatus(Order.Status.COMMITTED);
        persistence.update(committed);

        var confirmed = committed.withConfirmation(NOW.plusSeconds(60));
        persistence.update(confirmed);

        // Then: Final state persisted
        var retrieved = persistence.findById(order.orderId()).orElseThrow();
        assertThat(retrieved.status()).isEqualTo(Order.Status.CONFIRMED);
        assertThat(retrieved.confirmedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(retrieved.paymentId()).isNotNull();
    }

    @Test
    void orderIdentityIsImmutable() {
        // Given: Confirmed order
        var order = createTestOrder(UUID.randomUUID(), UUID.randomUUID());
        persistence.create(order);

        var confirmed = order.withConfirmation(NOW);
        persistence.update(confirmed);

        // When/Then: Attempt to modify total amount fails (database trigger)
        assertThatThrownBy(() ->
            jdbc.sql("UPDATE \"order\".purchase_order SET total_amount = 999.99 WHERE order_id = ?")
                .param(order.orderId())
                .update()
        ).hasMessageContaining("immutable");
    }

    @Test
    void orderLineEvidenceIsImmutable() {
        // Given: Order with lines
        var order = createTestOrder(UUID.randomUUID(), UUID.randomUUID());
        persistence.create(order);

        // When/Then: Attempt to modify line price fails (database trigger)
        assertThatThrownBy(() ->
            jdbc.sql("UPDATE \"order\".order_line SET unit_price = 999.99 WHERE order_id = ?")
                .param(order.orderId())
                .update()
        ).hasMessageContaining("immutable");
    }

    @Test
    void committedOperationIdempotency() {
        // Given: Order
        var order = createTestOrder(UUID.randomUUID(), UUID.randomUUID());
        persistence.create(order);

        UUID operationId = UUID.randomUUID();

        // When: Record operation twice
        boolean first = persistence.recordOperation(order.orderId(), operationId, "CREATE",
                Map.of("checkoutId", order.checkoutId().toString()));
        boolean second = persistence.recordOperation(order.orderId(), operationId, "CREATE",
                Map.of("checkoutId", order.checkoutId().toString()));

        // Then: First succeeds, second returns false (conflict)
        assertThat(first).isTrue();
        assertThat(second).isFalse();

        // And: Operation can be found
        var found = persistence.findOperation(operationId);
        assertThat(found).isPresent();
        assertThat(found.get().orderId()).isEqualTo(order.orderId());
        assertThat(found.get().operationType()).isEqualTo("CREATE");
    }

    @Test
    void findByOwnerReturnsOrderedByCreation() {
        // Given: Multiple orders for same owner
        UUID ownerId = UUID.randomUUID();

        var first = createTestOrderForOwner(ownerId, NOW.minusSeconds(120));
        var second = createTestOrderForOwner(ownerId, NOW.minusSeconds(60));
        var third = createTestOrderForOwner(ownerId, NOW);

        persistence.create(first);
        persistence.create(second);
        persistence.create(third);

        // When: Find by owner
        var orders = persistence.findByOwner(ownerId);

        // Then: Ordered by creation time descending
        assertThat(orders).hasSize(3);
        assertThat(orders.get(0).orderId()).isEqualTo(third.orderId());
        assertThat(orders.get(1).orderId()).isEqualTo(second.orderId());
        assertThat(orders.get(2).orderId()).isEqualTo(first.orderId());
    }

    private Order createTestOrder(UUID orderId, UUID checkoutId) {
        var lines = List.of(new OrderLine(1, "PROD-001", "VAR-A", 1,
                new BigDecimal("100.00"), new BigDecimal("100.00"),
                "product-evidence", "price-evidence", UUID.randomUUID(), null));
        return new Order(orderId, UUID.randomUUID(), checkoutId, UUID.randomUUID(), 1L,
                UUID.randomUUID(), null, Order.Status.CREATED, new BigDecimal("100.00"),
                "ZAR", NOW, null, null, lines);
    }

    private Order createTestOrderForOwner(UUID ownerId, Instant createdAt) {
        var lines = List.of(new OrderLine(1, "PROD-001", "VAR-A", 1,
                new BigDecimal("100.00"), new BigDecimal("100.00"),
                "product-evidence", "price-evidence", UUID.randomUUID(), null));
        return new Order(UUID.randomUUID(), ownerId, UUID.randomUUID(), UUID.randomUUID(), 1L,
                UUID.randomUUID(), null, Order.Status.CREATED, new BigDecimal("100.00"),
                "ZAR", createdAt, null, null, lines);
    }
}
