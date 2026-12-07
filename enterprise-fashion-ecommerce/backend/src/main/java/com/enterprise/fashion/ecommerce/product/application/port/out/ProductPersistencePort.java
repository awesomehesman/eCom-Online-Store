package com.enterprise.fashion.ecommerce.product.application.port.out;

import java.util.Optional;
import java.util.UUID;
import java.util.List;

import com.enterprise.fashion.ecommerce.product.domain.model.Product;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductLifecycle;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductRevision;

/**
 * Product-owned create/load and conditional Draft representation persistence; no publication authority.
 * Callers must provide an application-owned transaction: writable for create, and a
 * PostgreSQL repeatable-read or serializable snapshot for load. Failures propagate;
 * the owning application service must roll back failed creation rather than commit it.
 */
public interface ProductPersistencePort {
    /** Acquire the Product coverage write lock before any Product row locks in this transaction. */
    void lockSearchCoverageWitness();

    record CoverageWitness(UUID incarnation, long generation) {
        public CoverageWitness {
            if (incarnation == null || incarnation.equals(new UUID(0, 0))
                    || generation < 0 || generation == Long.MAX_VALUE) {
                throw new IllegalArgumentException("Invalid Product search coverage witness");
            }
        }

        @Override public String toString() { return "CoverageWitness[redacted]"; }
    }

    /** Read the Product-owned witness in the caller's owner transaction, without taking a write lock. */
    Optional<CoverageWitness> readSearchCoverageWitness();

    /** Atomically inserts the aggregate; existing identities are conflicts, never overwritten. */
    void create(Product product);

    /**
     * Replace Draft content/configurations/media under a database revision predicate. Requires a
     * writable repeatable-read transaction; false means the expected Draft revision no longer
     * matches. Retains established Variant identities and ownership; never deletes/recreates them.
     * Failures must roll back the entire transaction, including any successful parent write.
     */
    boolean replaceDraft(Product replacement, ProductRevision expectedRevision);

    /** Returns absence only when the Product does not exist; invalid stored state fails. */
    Optional<Product> load(ProductId id);

    /**
     * Bounded aggregate batch (at most 100 distinct IDs), returned in requested order, omitting
     * confirmed absent IDs only. Requires a repeatable-read snapshot; corruption/failures propagate.
     */
    List<Product> loadAll(List<ProductId> ids);

    /** Empty when the complete batch cannot fit the filtered Search Variant budget. */
    default Optional<List<Product>> loadAllForFilteredSearch(List<ProductId> ids) {
        return Optional.empty();
    }

    /**
     * Internal IDs in ascending unsigned UTF-8 byte order, strictly after the optional boundary.
     * Requires a consistent snapshot transaction. Limit is 1–101 (one lookahead beyond a
     * maximum-size page). Includes non-visible Products; failures must propagate.
     */
    List<ProductId> findProductIdsAfter(ProductId afterExclusive, int limit);
    /**
     * Same ordered keyset traversal, excluding only DRAFT/ARCHIVED parents. Candidates are
     * NOT eligible Products: publication evidence and current readiness remain unconfirmed.
     * Protected non-visible rows must not influence public page positions or scan budgets.
     */
    List<ProductId> findCatalogueCandidateIdsAfter(ProductId afterExclusive, int limit);

    /**
     * Atomically transitions lifecycle when expected state and representation revision match.
     * Returns false if Product does not exist, lifecycle does not match expected,
     * or concurrent modification occurred. Requires a writable transaction.
     * This operation does not change representation revision — lifecycle is independent.
     * No publication, visibility or authorization evidence is established.
     */
    boolean updateLifecycle(ProductId id, ProductRevision expectedRevision,
            ProductLifecycle expected, ProductLifecycle target);
}
