package com.enterprise.fashion.ecommerce.product.application.port.out;

import java.util.Optional;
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
}
