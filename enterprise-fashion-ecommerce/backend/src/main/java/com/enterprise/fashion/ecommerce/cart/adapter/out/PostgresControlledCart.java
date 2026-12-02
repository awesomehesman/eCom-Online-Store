package com.enterprise.fashion.ecommerce.cart.adapter.out;

import java.util.UUID;

import com.enterprise.fashion.ecommerce.cart.application.ControlledCart.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;

public final class PostgresControlledCart implements Store {
    private record Cart(UUID id, long revision) {}

    private final JdbcClient jdbc;
    private final TransactionOperations transactions;

    public PostgresControlledCart(JdbcClient jdbc, TransactionOperations transactions) {
        this.jdbc = jdbc;
        this.transactions = transactions;
    }

    @Override
    public Snapshot provision(Owner owner) {
        return transactions.execute(status -> {
            jdbc.sql("""
                    INSERT INTO cart.purchase_intent (cart_id, owner_id) VALUES (:cart, :owner)
                    ON CONFLICT (owner_id) DO NOTHING
                    """).param("cart", UUID.randomUUID()).param("owner", owner.id()).update();
            return snapshot(lock(owner));
        });
    }

    @Override
    public Snapshot read(Owner owner) {
        return transactions.execute(status -> snapshot(lock(owner)));
    }

    @Override
    public Outcome observe(Owner owner, Intent intent) {
        return transactions.execute(status -> observe(lock(owner), intent));
    }

    @Override
    public Outcome apply(Owner owner, Intent intent, int itemLimit) {
        return transactions.execute(status -> {
            Cart cart = lock(owner);
            if (cart == null) return Outcome.CONFLICT;
            Outcome seen = observe(cart, intent);
            if (seen != Outcome.ABSENT) return seen;
            if (cart.revision() != intent.revision()) return Outcome.CONFLICT;
            if (intent.action() == Action.ADD && snapshot(cart).items().size() >= itemLimit) return Outcome.CONFLICT;
            String statement = switch (intent.action()) {
                case ADD -> """
                        INSERT INTO cart.item (cart_id, product_reference, variant_reference, quantity)
                        VALUES (:cart, :product, :variant, :quantity) ON CONFLICT DO NOTHING
                        """;
                case REPLACE -> """
                        UPDATE cart.item SET quantity = :quantity
                        WHERE cart_id = :cart AND product_reference = :product AND variant_reference = :variant
                        """;
                case REMOVE -> """
                        DELETE FROM cart.item
                        WHERE cart_id = :cart AND product_reference = :product AND variant_reference = :variant
                        """;
            };
            if (subject(statement, cart.id(), intent).update() != 1) return Outcome.CONFLICT;
            subject("""
                    INSERT INTO cart.committed_operation
                    (cart_id, operation_id, expected_revision, action, product_reference, variant_reference, quantity)
                    VALUES (:cart, :operation, :revision, :action, :product, :variant, :quantity)
                    """, cart.id(), intent).param("operation", intent.operationId())
                    .param("revision", intent.revision()).param("action", intent.action().name()).update();
            jdbc.sql("UPDATE cart.purchase_intent SET revision = revision + 1 WHERE cart_id = :cart")
                    .param("cart", cart.id()).update();
            return Outcome.COMMITTED;
        });
    }

    private Cart lock(Owner owner) {
        return jdbc.sql("SELECT cart_id, revision FROM cart.purchase_intent WHERE owner_id = :owner FOR UPDATE")
                .param("owner", owner.id()).query((row, index) ->
                        new Cart(row.getObject(1, UUID.class), row.getLong(2))).optional().orElse(null);
    }

    private Snapshot snapshot(Cart cart) {
        if (cart == null) return null;
        var items = jdbc.sql("""
                SELECT product_reference, variant_reference, quantity FROM cart.item
                WHERE cart_id = :cart ORDER BY product_reference, variant_reference
                """).param("cart", cart.id()).query((row, index) ->
                        new Item(new Subject(row.getString(1), row.getString(2)), row.getInt(3))).list();
        return new Snapshot(cart.id(), cart.revision(), items);
    }

    private Outcome observe(Cart cart, Intent intent) {
        if (cart == null) return Outcome.ABSENT;
        return jdbc.sql("""
                SELECT expected_revision, action, product_reference, variant_reference, quantity
                FROM cart.committed_operation WHERE cart_id = :cart AND operation_id = :operation
                """).param("cart", cart.id()).param("operation", intent.operationId())
                .query((row, index) -> new Intent(intent.operationId(), row.getLong(1), Action.valueOf(row.getString(2)),
                        new Subject(row.getString(3), row.getString(4)), row.getInt(5)))
                .optional().map(saved -> saved.equals(intent) ? Outcome.COMMITTED : Outcome.CONFLICT).orElse(Outcome.ABSENT);
    }

    private JdbcClient.StatementSpec subject(String sql, UUID cart, Intent intent) {
        var statement = jdbc.sql(sql).param("cart", cart).param("product", intent.subject().productId())
                .param("variant", intent.subject().variantId());
        return sql.contains(":quantity") ? statement.param("quantity", intent.quantity()) : statement;
    }
}
