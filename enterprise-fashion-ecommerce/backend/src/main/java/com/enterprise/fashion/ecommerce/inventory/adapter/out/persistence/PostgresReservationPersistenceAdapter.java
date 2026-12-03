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
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationRecoveryStore;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationRecoveryAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Approval;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import com.enterprise.fashion.ecommerce.inventory.domain.model.StockReservation;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class PostgresReservationPersistenceAdapter implements ReservationPersistencePort, ReservationRecoveryStore {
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
                ) AS released
                FROM inventory.reservation_operation creation
                WHERE reservation_id = :id AND action = 'RESERVE'
                """).param("id", identity).query((row, index) -> new Stored(new StockReservation(identity,
                        resource(row), row.getString("checkout_reference"), row.getLong("quantity"),
                        instant(row, "recorded_at"), instant(row, "expires_at")),
                        row.getObject("operation_id", UUID.class), row.getBoolean("released"))).optional();
    }

    @Override
    public List<Long> activeQuantities(Resource resource, Instant time) {
        transaction();
        return forResource("""
                SELECT creation.quantity FROM inventory.reservation_operation creation
                WHERE creation.variant_reference = :variant AND creation.location_reference = :location
                  AND creation.action = 'RESERVE' AND creation.expires_at > :time
                  AND NOT EXISTS (SELECT 1 FROM inventory.reservation_operation effect
                                    WHERE effect.creation_operation = creation.operation_id)
                """, resource).param("time", timestamp(time)).query(Long.class).list();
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
