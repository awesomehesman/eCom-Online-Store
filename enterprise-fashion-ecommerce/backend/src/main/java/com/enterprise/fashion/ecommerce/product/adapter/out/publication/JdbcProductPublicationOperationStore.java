package com.enterprise.fashion.ecommerce.product.adapter.out.publication;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.MediaSubject;
import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.Snapshot;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductRevision;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Constructed only by a governed composition. No normal-startup bean registers this adapter. */
public final class JdbcProductPublicationOperationStore implements ProductPublicationOperationStore {
    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public JdbcProductPublicationOperationStore(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.json = Objects.requireNonNull(json);
    }

    @Override
    public Optional<PublicationState> lock(ProductId product) {
        requireTransaction();
        return jdbc.sql("""
                SELECT publication_generation, acceptance_epoch FROM product.product
                WHERE product_id = :product FOR UPDATE
                """).param("product", product.value())
                .query((rs, idx) -> new PublicationState(rs.getLong("publication_generation"), rs.getLong("acceptance_epoch")))
                .optional();
    }

    @Override
    public Optional<Entry> operation(UUID operation) {
        requireTransaction();
        return jdbc.sql("""
                SELECT * FROM product.publication_operation WHERE operation_id = :operation
                """).param("operation", operation).query(this::map).optional();
    }

    @Override
    public Optional<Entry> find(Scope scope, long generation, long acceptanceEpoch, Action action) {
        requireTransaction();
        return jdbc.sql("""
                SELECT * FROM product.publication_operation WHERE product_id = :product
                  AND revision = :revision AND generation = :generation AND acceptance_epoch = :epoch AND action = :action
                """).param("product", scope.product().value()).param("revision", scope.revision().value())
                .param("generation", generation).param("epoch", acceptanceEpoch)
                .param("action", action.name()).query(this::map).optional();
    }

    @Override
    public boolean invalidated(UUID acceptance) {
        requireTransaction();
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM product.publication_operation
                    WHERE target_id = :target AND action IN ('WITHDRAW', 'INVALIDATE'))
                """).param("target", acceptance).query(Boolean.class).single();
    }

    @Override
    public boolean boundMedia(Scope scope, MediaSubject subject) {
        requireTransaction();
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM product.product_image_association_binding binding
                  WHERE product_id = :product AND product_revision = :revision
                    AND association_revision = :associationRevision AND media_association_id = :media
                    AND asset_id = :asset AND asset_revision = :assetRevision
                    AND variant_id IS NOT DISTINCT FROM :variant
                    AND NOT EXISTS (SELECT 1 FROM product.product_image_evidence_withdrawal withdrawal
                                    WHERE withdrawal.binding_id = binding.binding_id))
                """).param("product", scope.product().value()).param("revision", scope.revision().value())
                .param("associationRevision", subject.associationRevision().value())
                .param("media", subject.mediaAssociationId()).param("asset", UUID.fromString(subject.assetId()))
                .param("assetRevision", subject.assetRevision())
                .param("variant", subject.variantId() == null ? null : subject.variantId().value())
                .query(Boolean.class).single();
    }

    @Override
    public boolean supportingEvidenceWithdrawn(UUID evidence) {
        requireTransaction();
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM product.product_image_evidence_withdrawal
                    WHERE technical_check_id = :evidence OR malware_observation_id = :evidence)
                """).param("evidence", evidence).query(Boolean.class).single();
    }

    @Override
    public boolean usageRightsWithdrawn(UUID rightsAcceptanceId) {
        requireTransaction();
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM product.product_image_evidence_withdrawal
                    WHERE usage_rights_acceptance_id = :evidence)
                """).param("evidence", rightsAcceptanceId).query(Boolean.class).single();
    }

    @Override
    public void append(Entry entry) {
        requireTransaction();
        String evidence;
        try {
            evidence = entry.evidence() == null ? null : json.writeValueAsString(entry.evidence());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Product publication evidence cannot be encoded", e);
        }
        jdbc.sql("""
                INSERT INTO product.publication_operation
                  (operation_id, product_id, revision, generation, acceptance_epoch, action, actor_id, approver_id,
                   independent_approval_required, correlation, evidence, target_id)
                VALUES (:operation, :product, :revision, :generation, :epoch, :action, :actor, :approver,
                        :independentApprovalRequired, :correlation, CAST(:evidence AS jsonb), :target)
                """).param("operation", entry.operation()).param("product", entry.scope().product().value())
                .param("revision", entry.scope().revision().value()).param("generation", entry.generation())
                .param("epoch", entry.acceptanceEpoch())
                .param("action", entry.action().name()).param("actor", entry.actor())
                .param("approver", entry.approver()).param("independentApprovalRequired", entry.independentApprovalRequired())
                .param("correlation", entry.correlation())
                .param("evidence", evidence).param("target", entry.target()).update();
    }

    @Override
    public void recordRightsAcceptance(RightsAcceptanceRef ref) {
        requireTransaction();
        jdbc.sql("""
                INSERT INTO product.product_usage_rights_acceptance
                  (acceptance_id, product_id, revision, media_association_id, publication_acceptance_id)
                VALUES (:acceptanceId, :product, :revision, :mediaAssociationId, :publicationAcceptanceId)
                """).param("acceptanceId", ref.acceptanceId())
                .param("product", ref.product().value())
                .param("revision", ref.revision().value())
                .param("mediaAssociationId", ref.mediaAssociationId())
                .param("publicationAcceptanceId", ref.publicationAcceptanceId())
                .update();
    }

    private Entry map(ResultSet row, int index) throws SQLException {
        String evidence = row.getString("evidence");
        try {
            return new Entry(row.getObject("operation_id", UUID.class),
                    new Scope(new ProductId(row.getString("product_id")), new ProductRevision(row.getString("revision"))),
                    row.getLong("generation"), row.getLong("acceptance_epoch"),
                    Action.valueOf(row.getString("action")),
                    row.getObject("actor_id", UUID.class), row.getObject("approver_id", UUID.class),
                    row.getBoolean("independent_approval_required"),
                    row.getString("correlation"), evidence == null ? null : json.readValue(evidence, Snapshot.class),
                    row.getObject("target_id", UUID.class));
        } catch (JsonProcessingException e) {
            throw new SQLException("Invalid stored Product publication evidence", e);
        }
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Product publication storage requires an owning transaction");
        }
    }
}
