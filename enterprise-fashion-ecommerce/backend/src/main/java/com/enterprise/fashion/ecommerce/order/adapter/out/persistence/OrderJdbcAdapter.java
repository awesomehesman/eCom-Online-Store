package com.enterprise.fashion.ecommerce.order.adapter.out.persistence;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.order.application.port.out.OrderPersistencePort;
import com.enterprise.fashion.ecommerce.order.domain.model.Order;
import com.enterprise.fashion.ecommerce.order.domain.model.OrderLine;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Order persistence adapter using Spring JdbcClient.
 * Maintains immutable purchase snapshots and audit trails.
 */
public final class OrderJdbcAdapter implements OrderPersistencePort {

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final ObjectMapper objectMapper;

    public OrderJdbcAdapter(JdbcClient jdbc, TransactionTemplate transactions, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean create(Order order) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            // Insert order
            int rows = jdbc.sql("""
                    INSERT INTO "order".purchase_order (
                        order_id, owner_id, checkout_id, cart_id, cart_revision,
                        commercial_quote_id, payment_id, status, total_amount, currency,
                        created_at, confirmed_at, failure_reason
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (checkout_id) DO NOTHING
                    """)
                    .param(order.orderId())
                    .param(order.ownerId())
                    .param(order.checkoutId())
                    .param(order.cartId())
                    .param(order.cartRevision())
                    .param(order.commercialQuoteId())
                    .param(order.paymentId())
                    .param(order.status().name())
                    .param(order.totalAmount())
                    .param(order.currency())
                    .param(Timestamp.from(order.createdAt()))
                    .param(order.confirmedAt() != null ? Timestamp.from(order.confirmedAt()) : null)
                    .param(order.failureReason())
                    .update();

            if (rows == 0) {
                return false;
            }

            // Insert order lines
            for (OrderLine line : order.lines()) {
                jdbc.sql("""
                        INSERT INTO "order".order_line (
                            order_id, line_number, product_reference, variant_reference,
                            quantity, unit_price, line_amount, product_evidence, price_evidence,
                            reservation_id, commitment_operation_id
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)
                        .param(order.orderId())
                        .param(line.lineNumber())
                        .param(line.productReference())
                        .param(line.variantReference())
                        .param(line.quantity())
                        .param(line.unitPrice())
                        .param(line.lineAmount())
                        .param(line.productEvidence())
                        .param(line.priceEvidence())
                        .param(line.reservationId())
                        .param(line.commitmentOperationId())
                        .update();
            }

            return true;
        }));
    }

    @Override
    public Optional<Order> findById(UUID orderId) {
        return jdbc.sql("""
                SELECT order_id, owner_id, checkout_id, cart_id, cart_revision,
                       commercial_quote_id, payment_id, status, total_amount, currency,
                       created_at, confirmed_at, failure_reason
                FROM "order".purchase_order
                WHERE order_id = ?
                """)
                .param(orderId)
                .query((rs, rowNum) -> mapOrder(
                        UUID.fromString(rs.getString("order_id")),
                        UUID.fromString(rs.getString("owner_id")),
                        UUID.fromString(rs.getString("checkout_id")),
                        UUID.fromString(rs.getString("cart_id")),
                        rs.getLong("cart_revision"),
                        UUID.fromString(rs.getString("commercial_quote_id")),
                        rs.getString("payment_id") != null ? UUID.fromString(rs.getString("payment_id")) : null,
                        Order.Status.valueOf(rs.getString("status")),
                        rs.getBigDecimal("total_amount"),
                        rs.getString("currency"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("confirmed_at") != null ? rs.getTimestamp("confirmed_at").toInstant() : null,
                        rs.getString("failure_reason")
                ))
                .optional();
    }

    @Override
    public Optional<Order> findByCheckout(UUID checkoutId) {
        return jdbc.sql("""
                SELECT order_id, owner_id, checkout_id, cart_id, cart_revision,
                       commercial_quote_id, payment_id, status, total_amount, currency,
                       created_at, confirmed_at, failure_reason
                FROM "order".purchase_order
                WHERE checkout_id = ?
                """)
                .param(checkoutId)
                .query((rs, rowNum) -> mapOrder(
                        UUID.fromString(rs.getString("order_id")),
                        UUID.fromString(rs.getString("owner_id")),
                        UUID.fromString(rs.getString("checkout_id")),
                        UUID.fromString(rs.getString("cart_id")),
                        rs.getLong("cart_revision"),
                        UUID.fromString(rs.getString("commercial_quote_id")),
                        rs.getString("payment_id") != null ? UUID.fromString(rs.getString("payment_id")) : null,
                        Order.Status.valueOf(rs.getString("status")),
                        rs.getBigDecimal("total_amount"),
                        rs.getString("currency"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("confirmed_at") != null ? rs.getTimestamp("confirmed_at").toInstant() : null,
                        rs.getString("failure_reason")
                ))
                .optional();
    }

    @Override
    public List<Order> findByOwner(UUID ownerId) {
        return jdbc.sql("""
                SELECT order_id, owner_id, checkout_id, cart_id, cart_revision,
                       commercial_quote_id, payment_id, status, total_amount, currency,
                       created_at, confirmed_at, failure_reason
                FROM "order".purchase_order
                WHERE owner_id = ?
                ORDER BY created_at DESC
                """)
                .param(ownerId)
                .query((rs, rowNum) -> mapOrder(
                        UUID.fromString(rs.getString("order_id")),
                        UUID.fromString(rs.getString("owner_id")),
                        UUID.fromString(rs.getString("checkout_id")),
                        UUID.fromString(rs.getString("cart_id")),
                        rs.getLong("cart_revision"),
                        UUID.fromString(rs.getString("commercial_quote_id")),
                        rs.getString("payment_id") != null ? UUID.fromString(rs.getString("payment_id")) : null,
                        Order.Status.valueOf(rs.getString("status")),
                        rs.getBigDecimal("total_amount"),
                        rs.getString("currency"),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("confirmed_at") != null ? rs.getTimestamp("confirmed_at").toInstant() : null,
                        rs.getString("failure_reason")
                ))
                .list();
    }

    @Override
    public boolean update(Order order) {
        int rows = jdbc.sql("""
                UPDATE "order".purchase_order
                SET payment_id = ?, status = ?, confirmed_at = ?, failure_reason = ?
                WHERE order_id = ?
                """)
                .param(order.paymentId())
                .param(order.status().name())
                .param(order.confirmedAt() != null ? Timestamp.from(order.confirmedAt()) : null)
                .param(order.failureReason())
                .param(order.orderId())
                .update();
        return rows > 0;
    }

    @Override
    public boolean recordOperation(UUID orderId, UUID operationId, String operationType, Object evidence) {
        try {
            String evidenceJson = objectMapper.writeValueAsString(evidence);
            int rows = jdbc.sql("""
                    INSERT INTO "order".committed_operation (order_id, operation_id, operation_type, evidence)
                    VALUES (?, ?, ?, ?::jsonb)
                    ON CONFLICT (operation_id) DO NOTHING
                    """)
                    .param(orderId)
                    .param(operationId)
                    .param(operationType)
                    .param(evidenceJson)
                    .update();
            return rows > 0;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid evidence", e);
        }
    }

    @Override
    public Optional<CommittedOperation> findOperation(UUID operationId) {
        return jdbc.sql("""
                SELECT order_id, operation_id, operation_type, evidence
                FROM "order".committed_operation
                WHERE operation_id = ?
                """)
                .param(operationId)
                .query((rs, rowNum) -> {
                    try {
                        return new CommittedOperation(rs.getObject("order_id", UUID.class),
                                rs.getObject("operation_id", UUID.class), rs.getString("operation_type"),
                                objectMapper.readValue(rs.getString("evidence"), Object.class));
                    } catch (JsonProcessingException malformed) {
                        throw new java.sql.SQLException("Invalid Order operation evidence", malformed);
                    }
                })
                .optional();
    }

    private Order mapOrder(UUID orderId, UUID ownerId, UUID checkoutId, UUID cartId, long cartRevision,
            UUID commercialQuoteId, UUID paymentId, Order.Status status, BigDecimal totalAmount,
            String currency, Instant createdAt, Instant confirmedAt, String failureReason) {
        List<OrderLine> lines = loadLines(orderId);
        return new Order(orderId, ownerId, checkoutId, cartId, cartRevision, commercialQuoteId,
                paymentId, status, totalAmount, currency, createdAt, confirmedAt, failureReason, lines);
    }

    private List<OrderLine> loadLines(UUID orderId) {
        return jdbc.sql("""
                SELECT line_number, product_reference, variant_reference, quantity,
                       unit_price, line_amount, product_evidence, price_evidence,
                       reservation_id, commitment_operation_id
                FROM "order".order_line
                WHERE order_id = ?
                ORDER BY line_number
                """)
                .param(orderId)
                .query((rs, rowNum) -> new OrderLine(
                        rs.getInt("line_number"),
                        rs.getString("product_reference"),
                        rs.getString("variant_reference"),
                        rs.getInt("quantity"),
                        rs.getBigDecimal("unit_price"),
                        rs.getBigDecimal("line_amount"),
                        rs.getString("product_evidence"),
                        rs.getString("price_evidence"),
                        UUID.fromString(rs.getString("reservation_id")),
                        rs.getString("commitment_operation_id") != null
                                ? UUID.fromString(rs.getString("commitment_operation_id")) : null
                ))
                .list();
    }
}
