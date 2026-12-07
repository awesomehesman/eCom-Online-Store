package com.enterprise.fashion.ecommerce.product.adapter.out.publication;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
    public Map<ProductId, PublicationState> lockAll(List<ProductId> products) {
        requireTransaction();
        if (products.isEmpty()) return Map.of();
        var ids = products.stream().map(ProductId::value).toList();
        // Lock in catalogue order (by product_id) to prevent deadlocks
        var locked = jdbc.sql("""
                SELECT product_id, publication_generation, acceptance_epoch FROM product.product
                WHERE product_id = ANY(:products) ORDER BY product_id FOR UPDATE
                """).param("products", ids.toArray(new String[0]))
                .query((rs, idx) -> Map.entry(
                        new ProductId(rs.getString("product_id")),
                        new PublicationState(rs.getLong("publication_generation"), rs.getLong("acceptance_epoch"))))
                .list();
        // Preserve requested order using LinkedHashMap
        var result = new LinkedHashMap<ProductId, PublicationState>();
        var lockMap = new java.util.HashMap<ProductId, PublicationState>();
        for (var entry : locked) {
            lockMap.put(entry.getKey(), entry.getValue());
        }
        for (ProductId product : products) {
            PublicationState state = lockMap.get(product);
            if (state != null) {
                result.put(product, state);
            }
        }
        return result;
    }

    @Override
    public Optional<Entry> operation(UUID operation) {
        requireTransaction();
        return jdbc.sql("""
                SELECT * FROM product.publication_operation WHERE operation_id = :operation
                """).param("operation", operation).query(this::map).optional();
    }

    @Override
    public Map<UUID, Entry> operationsAll(Set<UUID> operationIds) {
        requireTransaction();
        if (operationIds.isEmpty()) return Map.of();
        var ids = operationIds.toArray(new UUID[0]);
        var entries = jdbc.sql("""
                SELECT * FROM product.publication_operation WHERE operation_id = ANY(:operations)
                """).param("operations", ids).query(this::map).list();
        var result = new LinkedHashMap<UUID, Entry>();
        for (Entry entry : entries) {
            result.put(entry.operation(), entry);
        }
        return result;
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
    public Map<ProductId, Entry> findAllPublished(List<Scope> scopes, Map<ProductId, PublicationState> states) {
        requireTransaction();
        if (scopes.isEmpty()) return Map.of();
        // Build arrays for batch query - each scope needs its generation and epoch from states
        var products = new String[scopes.size()];
        var revisions = new String[scopes.size()];
        var generations = new Long[scopes.size()];
        var epochs = new Long[scopes.size()];
        int i = 0;
        for (Scope scope : scopes) {
            PublicationState state = states.get(scope.product());
            if (state == null) continue; // Skip if no state (product not locked)
            products[i] = scope.product().value();
            revisions[i] = scope.revision().value();
            generations[i] = state.generation();
            epochs[i] = state.acceptanceEpoch();
            i++;
        }
        if (i == 0) return Map.of();
        // Use VALUES clause to join scope parameters with the query
        var entries = jdbc.sql("""
                SELECT op.* FROM product.publication_operation op
                INNER JOIN (
                    SELECT unnest(:products::text[]) AS product_id,
                           unnest(:revisions::text[]) AS revision,
                           unnest(:generations::bigint[]) AS generation,
                           unnest(:epochs::bigint[]) AS acceptance_epoch
                ) params ON op.product_id = params.product_id
                        AND op.revision = params.revision
                        AND op.generation = params.generation
                        AND op.acceptance_epoch = params.acceptance_epoch
                        AND op.action = 'PUBLISH'
                """).param("products", java.util.Arrays.copyOf(products, i))
                .param("revisions", java.util.Arrays.copyOf(revisions, i))
                .param("generations", java.util.Arrays.copyOf(generations, i))
                .param("epochs", java.util.Arrays.copyOf(epochs, i))
                .query(this::map).list();
        var result = new LinkedHashMap<ProductId, Entry>();
        for (Entry entry : entries) {
            result.put(entry.scope().product(), entry);
        }
        return result;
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
    public Set<UUID> invalidatedAll(Set<UUID> acceptanceIds) {
        requireTransaction();
        if (acceptanceIds.isEmpty()) return Set.of();
        var ids = acceptanceIds.toArray(new UUID[0]);
        var invalidated = jdbc.sql("""
                SELECT DISTINCT target_id FROM product.publication_operation
                WHERE target_id = ANY(:targets) AND action IN ('WITHDRAW', 'INVALIDATE')
                """).param("targets", ids)
                .query((rs, idx) -> rs.getObject("target_id", UUID.class)).list();
        return new LinkedHashSet<>(invalidated);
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
    public Set<BindingKey> boundMediaAll(List<BindingKey> bindings, Map<BindingKey, MediaSubject> subjectsByBinding) {
        requireTransaction();
        if (bindings.isEmpty()) return Set.of();
        // Build arrays for batch query
        int size = bindings.size();
        var products = new String[size];
        var revisions = new String[size];
        var associationRevisions = new String[size];
        var medias = new String[size];
        var assets = new UUID[size];
        var assetRevisions = new String[size];
        var variants = new String[size];
        int i = 0;
        for (BindingKey binding : bindings) {
            MediaSubject subject = subjectsByBinding.get(binding);
            if (subject == null) continue;
            products[i] = binding.product().value();
            revisions[i] = binding.revision().value();
            associationRevisions[i] = subject.associationRevision().value();
            medias[i] = subject.mediaAssociationId();
            assets[i] = UUID.fromString(subject.assetId());
            assetRevisions[i] = subject.assetRevision();
            variants[i] = subject.variantId() == null ? null : subject.variantId().value();
            i++;
        }
        if (i == 0) return Set.of();
        var bound = jdbc.sql("""
                SELECT params.product_id, params.revision, params.media_association_id
                FROM (
                    SELECT unnest(:products::text[]) AS product_id,
                           unnest(:revisions::text[]) AS revision,
                           unnest(:associationRevisions::text[]) AS association_revision,
                           unnest(:medias::text[]) AS media_association_id,
                           unnest(:assets::uuid[]) AS asset_id,
                           unnest(:assetRevisions::text[]) AS asset_revision,
                           unnest(:variants::text[]) AS variant_id
                ) params
                WHERE EXISTS (
                    SELECT 1 FROM product.product_image_association_binding binding
                    WHERE binding.product_id = params.product_id
                      AND binding.product_revision = params.revision
                      AND binding.association_revision = params.association_revision
                      AND binding.media_association_id = params.media_association_id
                      AND binding.asset_id = params.asset_id
                      AND binding.asset_revision = params.asset_revision
                      AND binding.variant_id IS NOT DISTINCT FROM params.variant_id
                      AND NOT EXISTS (
                          SELECT 1 FROM product.product_image_evidence_withdrawal withdrawal
                          WHERE withdrawal.binding_id = binding.binding_id
                      )
                )
                """).param("products", java.util.Arrays.copyOf(products, i))
                .param("revisions", java.util.Arrays.copyOf(revisions, i))
                .param("associationRevisions", java.util.Arrays.copyOf(associationRevisions, i))
                .param("medias", java.util.Arrays.copyOf(medias, i))
                .param("assets", java.util.Arrays.copyOf(assets, i))
                .param("assetRevisions", java.util.Arrays.copyOf(assetRevisions, i))
                .param("variants", java.util.Arrays.copyOf(variants, i))
                .query((rs, idx) -> new BindingKey(
                        new ProductId(rs.getString("product_id")),
                        new ProductRevision(rs.getString("revision")),
                        rs.getString("media_association_id")))
                .list();
        return new LinkedHashSet<>(bound);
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
    public Set<UUID> supportingEvidenceWithdrawnAll(Set<UUID> evidenceIds) {
        requireTransaction();
        if (evidenceIds.isEmpty()) return Set.of();
        var ids = evidenceIds.toArray(new UUID[0]);
        var withdrawn = jdbc.sql("""
                SELECT DISTINCT COALESCE(technical_check_id, malware_observation_id) AS evidence_id
                FROM product.product_image_evidence_withdrawal
                WHERE technical_check_id = ANY(:evidences) OR malware_observation_id = ANY(:evidences)
                """).param("evidences", ids)
                .query((rs, idx) -> rs.getObject("evidence_id", UUID.class)).list();
        return new LinkedHashSet<>(withdrawn);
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
    public Set<UUID> usageRightsWithdrawnAll(Set<UUID> rightsAcceptanceIds) {
        requireTransaction();
        if (rightsAcceptanceIds.isEmpty()) return Set.of();
        var ids = rightsAcceptanceIds.toArray(new UUID[0]);
        var withdrawn = jdbc.sql("""
                SELECT DISTINCT usage_rights_acceptance_id FROM product.product_image_evidence_withdrawal
                WHERE usage_rights_acceptance_id = ANY(:evidences)
                """).param("evidences", ids)
                .query((rs, idx) -> rs.getObject("usage_rights_acceptance_id", UUID.class)).list();
        return new LinkedHashSet<>(withdrawn);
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
