package com.enterprise.fashion.ecommerce.checkout.adapter.out;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Attempt;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Context;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Store;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.PurchaseClaim;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class PostgresControlledCheckout implements Store {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public PostgresControlledCheckout(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override public Optional<Attempt> initiated(Context scope, UUID operation) {
        return jdbc.sql("""
                SELECT a.checkout_id, a.owner_id, a.cart_id, a.cart_revision, a.initiation_id,
                       r.revision, FALSE AS terminal, r.evidence
                FROM checkout.attempt a JOIN checkout.attempt_revision r
                    ON r.checkout_id = a.checkout_id AND r.revision = 0
                WHERE a.owner_id = :owner AND a.cart_id = :cart AND a.initiation_id = :operation
                """).param("owner", scope.owner()).param("cart", scope.cart())
                .param("operation", operation).query(this::read).optional();
    }

    @Override public Optional<Attempt> active(Context scope) {
        return query("AND NOT terminal", scope).query(this::read).optional();
    }

    @Override public Optional<Attempt> find(Context scope, UUID id) {
        return query("AND checkout_id = :key", scope).param("key", id).query(this::read).optional();
    }

    @Override public boolean insert(Attempt attempt) {
        return jdbc.sql("""
                INSERT INTO checkout.attempt
                    (checkout_id, owner_id, cart_id, cart_revision, initiation_id, revision, terminal, evidence)
                VALUES (:id, :owner, :cart, :cartRevision, :operation, :revision, :terminal, CAST(:evidence AS jsonb))
                ON CONFLICT DO NOTHING
                """).param("id", attempt.id()).param("owner", attempt.context().owner())
                .param("cart", attempt.context().cart()).param("cartRevision", attempt.cartRevision())
                .param("operation", attempt.initiation()).param("revision", attempt.revision())
                .param("terminal", attempt.terminal()).param("evidence", json(attempt)).update() == 1;
    }

    @Override public boolean update(Attempt attempt) {
        return jdbc.sql("""
                UPDATE checkout.attempt SET revision = :revision, terminal = :terminal, evidence = CAST(:evidence AS jsonb)
                WHERE checkout_id = :id AND owner_id = :owner AND cart_id = :cart AND revision = :prior AND NOT terminal
                """).param("id", attempt.id()).param("owner", attempt.context().owner()).param("cart", attempt.context().cart())
                .param("revision", attempt.revision()).param("prior", attempt.revision() - 1)
                .param("terminal", attempt.terminal()).param("evidence", json(attempt)).update() == 1;
    }

    @Override public Optional<PurchaseClaim> claim(Context scope, UUID checkout) {
        return jdbc.sql("""
                SELECT operation_id, checkout_revision, evidence FROM checkout.purchase_claim
                WHERE owner_id = :owner AND cart_id = :cart AND checkout_id = :checkout
                """).param("owner", scope.owner()).param("cart", scope.cart()).param("checkout", checkout)
                .query((row, index) -> {
                    try {
                        var claim = json.readValue(row.getString("evidence"), PurchaseClaim.class);
                        if (!scope.equals(claim.intent().context()) || !checkout.equals(claim.intent().checkout())
                                || !row.getObject("operation_id", UUID.class).equals(claim.intent().operation())
                                || row.getLong("checkout_revision") != claim.intent().revision()) {
                            throw new SQLException("Purchase evidence conflicts with persisted identity");
                        }
                        return claim;
                    } catch (JsonProcessingException invalid) {
                        throw new SQLException("Invalid purchase evidence", invalid);
                    }
                }).optional();
    }

    @Override public boolean insertClaim(PurchaseClaim claim) {
        var intent = claim.intent();
        return jdbc.sql("""
                WITH locked AS (
                    SELECT checkout_id, owner_id, cart_id, revision FROM checkout.attempt
                    WHERE checkout_id = :checkout AND owner_id = :owner AND cart_id = :cart
                      AND revision = :revision AND NOT terminal AND evidence->>'status' = 'READY'
                    FOR UPDATE
                )
                INSERT INTO checkout.purchase_claim (operation_id, checkout_id, owner_id, cart_id, checkout_revision, evidence)
                SELECT :operation, checkout_id, owner_id, cart_id, revision, CAST(:evidence AS jsonb) FROM locked
                ON CONFLICT DO NOTHING
                """).param("checkout", intent.checkout()).param("owner", intent.context().owner())
                .param("cart", intent.context().cart()).param("revision", intent.revision())
                .param("operation", intent.operation()).param("evidence", json(claim)).update() == 1;
    }

    @Override public boolean startDispatch(PurchaseClaim claim) {
        return jdbc.sql("""
                INSERT INTO checkout.purchase_dispatch (operation_id) VALUES (:operation)
                ON CONFLICT DO NOTHING
                """).param("operation", claim.intent().operation()).update() == 1;
    }

    @Override public boolean dispatchStarted(PurchaseClaim claim) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM checkout.purchase_dispatch WHERE operation_id = :operation)")
                .param("operation", claim.intent().operation()).query(Boolean.class).single();
    }

    private JdbcClient.StatementSpec query(String predicate, Context scope) {
        return jdbc.sql("""
                SELECT checkout_id, owner_id, cart_id, cart_revision, initiation_id, revision, terminal, evidence
                FROM checkout.attempt WHERE owner_id = :owner AND cart_id = :cart
                """ + predicate)
                .param("owner", scope.owner()).param("cart", scope.cart());
    }

    private Attempt read(ResultSet row, int index) throws SQLException {
        try {
            var attempt = json.readValue(row.getString("evidence"), Attempt.class);
            if (attempt == null || !row.getObject("checkout_id", UUID.class).equals(attempt.id())
                    || !row.getObject("owner_id", UUID.class).equals(attempt.context().owner())
                    || !row.getObject("cart_id", UUID.class).equals(attempt.context().cart())
                    || !row.getObject("initiation_id", UUID.class).equals(attempt.initiation())
                    || row.getLong("cart_revision") != attempt.cartRevision()
                    || row.getLong("revision") != attempt.revision() || row.getBoolean("terminal") != attempt.terminal()) {
                throw new SQLException("Checkout evidence does not match its durable scope");
            }
            return attempt;
        } catch (JsonProcessingException malformed) {
            throw new SQLException("Invalid Checkout evidence", malformed);
        }
    }

    private String json(Object attempt) {
        try {
            return json.writeValueAsString(attempt);
        } catch (JsonProcessingException malformed) {
            throw new IllegalArgumentException("Invalid Checkout evidence", malformed);
        }
    }
}
