package com.enterprise.fashion.ecommerce.inventory.adapter.out.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Action;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Authorized;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Intent;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Explicitly composed for isolated acceptance. Reads and writes only the Inventory schema. */
public final class PostgresStockPersistenceAdapter implements StockPersistencePort {
    private final JdbcClient jdbc;

    public PostgresStockPersistenceAdapter(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public Optional<Intent> find(Resource resource) {
        transaction();
        return jdbc.sql("""
                SELECT operation_id, product_reference, variant_reference, location_reference, quantity, correlation
                FROM inventory.stock_initialization WHERE variant_reference = :variant AND location_reference = :location
                """).param("variant", resource.association().variantReference()).param("location", resource.location())
                .query(this::map).optional();
    }

    @Override
    public Optional<Intent> findOperation(UUID operation) {
        transaction();
        return jdbc.sql("""
                SELECT operation_id, product_reference, variant_reference, location_reference, quantity, correlation
                FROM inventory.stock_initialization WHERE operation_id = :operation
                """).param("operation", operation).query(this::map).optional();
    }

    @Override
    public boolean insert(Authorized authorization) {
        transaction();
        var context = authorization.context();
        if (context == null || context.action() != Action.INITIALIZE || !authorization.permits(context)) {
            throw new IllegalArgumentException("Current Inventory initialization authority required");
        }
        var intent = context.intent();
        var resource = intent.stock().resource();
        var association = resource.association();
        if (!context.location().matches(resource.location())
                || !association.productReference().equals(context.product().productReference())
                || !association.variantReference().equals(context.product().variantReference())) {
            throw new IllegalArgumentException("Inventory audit subject mismatch");
        }
        return jdbc.sql("""
                INSERT INTO inventory.stock_initialization (
                  variant_reference, location_reference, product_reference, quantity, operation_id, correlation,
                  product_lifecycle, product_revision, location_evidence, actor, assignment_reference,
                  assurance_reference, decision_reference, independent_approval_required, approver, approval_reference)
                VALUES (:variant, :location, :product, :quantity, :operation, :correlation,
                  :lifecycle, :revision, :locationEvidence, :actor, :assignment, :assurance, :decision,
                  :approvalRequired, :approver, :approvalReference)
                ON CONFLICT DO NOTHING
                """).param("variant", association.variantReference()).param("location", resource.location())
                .param("product", association.productReference()).param("quantity", intent.stock().quantity())
                .param("operation", intent.operation()).param("correlation", intent.correlation())
                .param("lifecycle", context.product().lifecycle().name())
                .param("revision", context.product().representationRevision())
                .param("locationEvidence", context.location().reference()).param("actor", authorization.principal())
                .param("assignment", authorization.assignment()).param("assurance", authorization.assurance())
                .param("decision", authorization.decision()).param("approvalRequired", authorization.approval() != null)
                .param("approver", authorization.approval() == null ? null : authorization.approval().principal())
                .param("approvalReference", authorization.approval() == null ? null : authorization.approval().reference())
                .update() == 1;
    }

    private Intent map(ResultSet row, int index) throws SQLException {
        var association = new InventoryResourceReference(row.getString("product_reference"), row.getString("variant_reference"));
        var resource = new Resource(association, row.getString("location_reference"));
        return new Intent(row.getObject("operation_id", UUID.class), new Stock(resource, row.getLong("quantity")),
                row.getString("correlation"));
    }

    private static void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Inventory persistence requires an owning transaction");
        }
    }
}
