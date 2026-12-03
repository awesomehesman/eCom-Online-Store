package com.enterprise.fashion.ecommerce.inventory.adapter.out.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Action;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Grant;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Intent;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Binding;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.InventoryCommitmentStore;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationRecoveryAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Approval;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import com.enterprise.fashion.ecommerce.inventory.domain.model.StockReservation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class PostgresReservationPersistenceAdapter implements ReservationPersistencePort, InventoryCommitmentStore {
    private final JdbcClient jdbc;

    public PostgresReservationPersistenceAdapter(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public Optional<Stock> lockStock(Resource resource) {
        transaction();
        if (!"read committed".equals(jdbc.sql("SELECT current_setting('transaction_isolation')").query(String.class).single())
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Reservation ordering requires writable READ COMMITTED");
        }
        return forResource("""
                SELECT product_reference, variant_reference, location_reference, quantity
                  FROM inventory.stock_initialization
                 WHERE variant_reference = :variant AND location_reference = :location FOR UPDATE
                """, resource).query((row, index) -> new Stock(resource(row), row.getLong("quantity"))).optional();
    }

    @Override
    public boolean observeTime(Resource resource, Instant time) {
        transaction();
        return forResource("""
                INSERT INTO inventory.reservation_time (variant_reference, location_reference, observed_at)
                VALUES (:variant, :location, :time)
                ON CONFLICT (variant_reference, location_reference) DO UPDATE SET observed_at = EXCLUDED.observed_at
                WHERE inventory.reservation_time.observed_at <= EXCLUDED.observed_at
                """, resource).param("time", timestamp(time)).update() == 1;
    }

    @Override
    public Optional<Operation> operation(UUID operation) {
        transaction();
        return jdbc.sql("SELECT * FROM inventory.reservation_operation WHERE operation_id = :operation")
                .param("operation", operation).query((row, index) -> new Operation(new Intent(operation,
                        Action.valueOf(row.getString("action")), row.getObject("reservation_id", UUID.class),
                        resource(row), row.getString("checkout_reference"), row.getLong("quantity"),
                        row.getString("correlation")), instant(row, "expires_at"))).optional();
    }

    @Override
    public Optional<Stored> reservation(UUID identity) {
        transaction();
        return jdbc.sql("""
                SELECT creation.*, EXISTS (
                    SELECT 1 FROM inventory.reservation_operation effect
                     WHERE effect.creation_operation = creation.operation_id
                ) AS released, EXISTS (
                    SELECT 1 FROM inventory.stock_commitment commitment
                     WHERE commitment.creation_operation = creation.operation_id
                ) AS converted
                FROM inventory.reservation_operation creation
                WHERE reservation_id = :id AND action = 'RESERVE'
                """).param("id", identity).query((row, index) -> new Stored(new StockReservation(identity,
                        resource(row), row.getString("checkout_reference"), row.getLong("quantity"),
                        instant(row, "recorded_at"), instant(row, "expires_at")),
                        row.getObject("operation_id", UUID.class), row.getBoolean("released"), row.getBoolean("converted"))).optional();
    }

    @Override
    public List<Long> activeQuantities(Resource resource, Instant time) {
        transaction();
        return forResource("""
                SELECT inventory.active_obligations(:variant, :location, :time)
                """, resource).param("time", timestamp(time)).query(Long.class).list();
    }

    @Override
    public Optional<Committed> commitment(UUID conversionOperation) {
        transaction();
        return jdbc.sql("""
                SELECT c.*, original.correlation, r.operation_id AS release_operation
                FROM inventory.stock_commitment c
                JOIN inventory.reservation_operation original ON original.operation_id = c.creation_operation
                LEFT JOIN inventory.stock_commitment_release r ON r.commitment_operation = c.operation_id
                WHERE c.operation_id = :operation
                """).param("operation", conversionOperation).query((row, index) -> {
                    var original = new ControlledReservationRecovery.Binding(
                            row.getObject("creation_operation", UUID.class), row.getObject("reservation_id", UUID.class),
                            row.getString("product_reference"), row.getString("variant_reference"),
                            row.getString("location_reference"), row.getString("checkout_line"), row.getLong("quantity"),
                            row.getString("correlation"));
                    var binding = new Binding(conversionOperation, original, row.getObject("order_id", UUID.class),
                            row.getObject("order_item", UUID.class));
                    return new Committed(binding, instant(row, "recorded_at"), row.getObject("release_operation", UUID.class));
                }).optional();
    }

    @Override
    public boolean appendCommitment(Binding binding, Instant time, UUID actor, String authorization) {
        transaction();
        var original = binding.original();
        return jdbc.sql("""
                INSERT INTO inventory.stock_commitment (operation_id, reservation_id, creation_operation, checkout_line,
                    order_id, order_item, product_reference, variant_reference, location_reference, quantity, recorded_at,
                    actor, authorization_reference)
                VALUES (:operation, :reservation, :creation, :checkout, :order, :item, :product, :variant, :location,
                    :quantity, :time, :actor, :authorization) ON CONFLICT DO NOTHING
                """).param("operation", binding.conversionOperation()).param("reservation", original.reservation())
                .param("creation", original.creationOperation()).param("checkout", original.checkoutLine())
                .param("order", binding.order()).param("item", binding.orderItem()).param("product", original.productId())
                .param("variant", original.variantId()).param("location", original.location()).param("quantity", original.quantity())
                .param("time", timestamp(time)).param("actor", actor).param("authorization", authorization).update() == 1;
    }

    @Override
    public boolean appendCommitmentRelease(UUID operation, UUID conversionOperation, Instant time,
            UUID actor, String authorization) {
        transaction();
        return jdbc.sql("""
                INSERT INTO inventory.stock_commitment_release
                    (operation_id, commitment_operation, recorded_at, actor, authorization_reference)
                VALUES (:operation, :conversion, :time, :actor, :authorization) ON CONFLICT DO NOTHING
                """).param("operation", operation).param("conversion", conversionOperation).param("time", timestamp(time))
                .param("actor", actor).param("authorization", authorization).update() == 1;
    }

    @Override
    public boolean append(Grant grant, Instant time, Instant expiresAt, UUID creationOperation) {
        transaction();
        if (grant.context() == null || !grant.permits(grant.context())) {
            throw new IllegalArgumentException("Current reservation authority required");
        }
        var context = grant.context();
        return appendEffect(context.intent(), time, expiresAt, creationOperation, grant.actor(),
                grant.assignment(), grant.assurance(), grant.decision(), grant.approval(),
                context.policy().reference(), context.product().representationRevision(), context.location().reference());
    }

    @Override
    public boolean appendRecoveredRelease(Intent intent, ReservationRecoveryAuthority.Grant grant, Instant time,
            Instant expiry, UUID creationOperation) {
        transaction();
        var request = grant.request();
        var binding = request.binding();
        if (request.action() != ControlledReservationRecovery.Action.RELEASE || !grant.permits(request)
                || !intent.action().name().equals("RELEASE") || !intent.operation().equals(request.releaseOperation())
                || !intent.correlation().equals(request.releaseCorrelation())
                || !creationOperation.equals(binding.creationOperation())
                || !intent.reservation().equals(binding.reservation()) || !intent.checkout().equals(binding.checkoutLine())
                || intent.quantity() != binding.quantity()
                || !intent.resource().association().productReference().equals(binding.productId())
                || !intent.resource().association().variantReference().equals(binding.variantId())
                || !intent.resource().location().equals(binding.location())) {
            throw new IllegalArgumentException("Exact recovery authority required");
        }
        var original = jdbc.sql("""
                SELECT policy_reference, product_revision, location_evidence FROM inventory.reservation_operation
                WHERE operation_id = :operation AND action = 'RESERVE'
                """).param("operation", creationOperation).query((row, index) ->
                        new String[] {row.getString(1), row.getString(2), row.getString(3)}).single();
        return appendEffect(intent, time, expiry, creationOperation, grant.actor(), grant.assignment(),
                grant.assurance(), grant.decision(), grant.approval(), original[0], original[1], original[2]);
    }

    private boolean appendEffect(Intent intent, Instant time, Instant expiresAt, UUID creationOperation, UUID actor,
            String assignment, String assurance, String decision, Approval approval, String policy,
            String revision, String locationEvidence) {
        return forResource("""
                INSERT INTO inventory.reservation_operation (
                    operation_id, action, reservation_id, product_reference, variant_reference, location_reference,
                    checkout_reference, quantity, recorded_at, expires_at, creation_operation, correlation,
                    actor, assignment_reference, assurance_reference, decision_reference, approver,
                    approval_reference, policy_reference, product_revision, location_evidence)
                VALUES (:operation, :action, :reservation, :product, :variant, :location, :checkout, :quantity,
                    :time, :expires, :creation, :correlation, :actor, :assignment, :assurance, :decision,
                    :approver, :approval, :policy, :revision, :locationEvidence)
                ON CONFLICT DO NOTHING
                """, intent.resource()).param("operation", intent.operation()).param("action", intent.action().name())
                .param("reservation", intent.reservation()).param("product", intent.resource().association().productReference())
                .param("checkout", intent.checkout()).param("quantity", intent.quantity()).param("time", timestamp(time))
                .param("expires", timestamp(expiresAt)).param("creation", creationOperation).param("correlation", intent.correlation())
                .param("actor", actor).param("assignment", assignment).param("assurance", assurance)
                .param("decision", decision).param("approver", approval == null ? null : approval.principal())
                .param("approval", approval == null ? null : approval.reference())
                .param("policy", policy).param("revision", revision)
                .param("locationEvidence", locationEvidence).update() == 1;
    }

    private JdbcClient.StatementSpec forResource(String statement, Resource resource) {
        return jdbc.sql(statement).param("variant", resource.association().variantReference())
                .param("location", resource.location());
    }

    private static Resource resource(ResultSet row) throws SQLException {
        return new Resource(new InventoryResourceReference(row.getString("product_reference"),
                row.getString("variant_reference")), row.getString("location_reference"));
    }

    private static OffsetDateTime timestamp(Instant time) { return time.atOffset(ZoneOffset.UTC); }

    private static Instant instant(ResultSet row, String field) throws SQLException {
        return row.getObject(field, OffsetDateTime.class).toInstant();
    }

    private static void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Inventory reservation persistence requires a transaction");
        }
    }
}
