package com.enterprise.fashion.ecommerce.product.application.port.out;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.MediaSubject;
import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.Snapshot;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductRevision;

/** Transaction-bound Product-owned storage. Entries are immutable operation and audit facts. */
public interface ProductPublicationOperationStore {
    enum Action { ACCEPT, PUBLISH, INVALIDATE, WITHDRAW, UNPUBLISH, RENEW_EPOCH }

    record Scope(ProductId product, ProductRevision revision) {}

    record PublicationState(long generation, long acceptanceEpoch) {}

    record Entry(UUID operation, Scope scope, long generation, long acceptanceEpoch, Action action, UUID actor,
            UUID approver, boolean independentApprovalRequired, String correlation, Snapshot evidence, UUID target) {}

    record RightsAcceptanceRef(UUID acceptanceId, ProductId product, ProductRevision revision,
            String mediaAssociationId, UUID publicationAcceptanceId) {}

    Optional<PublicationState> lock(ProductId product);
    Optional<Entry> operation(UUID operation);
    Optional<Entry> find(Scope scope, long generation, long acceptanceEpoch, Action action);
    boolean invalidated(UUID acceptance);
    boolean boundMedia(Scope scope, MediaSubject subject);
    boolean supportingEvidenceWithdrawn(UUID evidence);
    boolean usageRightsWithdrawn(UUID rightsAcceptanceId);
    void append(Entry entry);
    void recordRightsAcceptance(RightsAcceptanceRef ref);

    // Batch operations for search performance - single-query alternatives to per-product loops

    /** Lock all products in catalogue order and return their publication states in one query. */
    default Map<ProductId, PublicationState> lockAll(List<ProductId> products) {
        // Default implementation falls back to per-product locking
        var result = new java.util.LinkedHashMap<ProductId, PublicationState>();
        for (ProductId product : products) {
            lock(product).ifPresent(state -> result.put(product, state));
        }
        return result;
    }

    /** Find PUBLISH entries for all scopes in one query. Returns entries keyed by product ID. */
    default Map<ProductId, Entry> findAllPublished(List<Scope> scopes, Map<ProductId, PublicationState> states) {
        // Default implementation falls back to per-scope find
        var result = new java.util.LinkedHashMap<ProductId, Entry>();
        for (Scope scope : scopes) {
            PublicationState state = states.get(scope.product());
            if (state != null) {
                find(scope, state.generation(), state.acceptanceEpoch(), Action.PUBLISH)
                        .ifPresent(entry -> result.put(scope.product(), entry));
            }
        }
        return result;
    }

    /** Load all acceptance entries by operation IDs in one query. */
    default Map<UUID, Entry> operationsAll(Set<UUID> operationIds) {
        // Default implementation falls back to per-operation lookup
        var result = new java.util.LinkedHashMap<UUID, Entry>();
        for (UUID operationId : operationIds) {
            operation(operationId).ifPresent(entry -> result.put(operationId, entry));
        }
        return result;
    }

    /** Check which acceptances have been invalidated in one query. */
    default Set<UUID> invalidatedAll(Set<UUID> acceptanceIds) {
        // Default implementation falls back to per-acceptance check
        var result = new java.util.LinkedHashSet<UUID>();
        for (UUID acceptanceId : acceptanceIds) {
            if (invalidated(acceptanceId)) {
                result.add(acceptanceId);
            }
        }
        return result;
    }

    /** Check which evidence IDs have been withdrawn in one query. */
    default Set<UUID> supportingEvidenceWithdrawnAll(Set<UUID> evidenceIds) {
        // Default implementation falls back to per-evidence check
        var result = new java.util.LinkedHashSet<UUID>();
        for (UUID evidenceId : evidenceIds) {
            if (supportingEvidenceWithdrawn(evidenceId)) {
                result.add(evidenceId);
            }
        }
        return result;
    }

    /** Check which usage rights have been withdrawn in one query. */
    default Set<UUID> usageRightsWithdrawnAll(Set<UUID> rightsAcceptanceIds) {
        // Default implementation falls back to per-rights check
        var result = new java.util.LinkedHashSet<UUID>();
        for (UUID rightsAcceptanceId : rightsAcceptanceIds) {
            if (usageRightsWithdrawn(rightsAcceptanceId)) {
                result.add(rightsAcceptanceId);
            }
        }
        return result;
    }

    /** Batch binding key for bound media check. */
    record BindingKey(ProductId product, ProductRevision revision, String mediaAssociationId) {}

    /** Check which media bindings are still bound (not withdrawn) in one query. */
    default Set<BindingKey> boundMediaAll(List<BindingKey> bindings, Map<BindingKey, MediaSubject> subjectsByBinding) {
        // Default implementation falls back to per-binding check
        var result = new java.util.LinkedHashSet<BindingKey>();
        for (BindingKey binding : bindings) {
            MediaSubject subject = subjectsByBinding.get(binding);
            if (subject != null && boundMedia(new Scope(binding.product(), binding.revision()), subject)) {
                result.add(binding);
            }
        }
        return result;
    }
}
