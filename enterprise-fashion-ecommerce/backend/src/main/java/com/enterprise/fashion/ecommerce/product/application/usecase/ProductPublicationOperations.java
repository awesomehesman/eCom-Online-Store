package com.enterprise.fashion.ecommerce.product.application.usecase;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;

import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.Availability;
import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.MediaSubject;
import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.Snapshot;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPersistencePort;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPersistencePort.CoverageWitness;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Action;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.BindingKey;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Entry;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.PublicationState;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.RightsAcceptanceRef;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Scope;
import com.enterprise.fashion.ecommerce.product.application.visibility.ProductPublicationReadiness.Outcome;
import com.enterprise.fashion.ecommerce.product.application.visibility.ProductVisibilityReadiness;
import com.enterprise.fashion.ecommerce.product.domain.model.Product;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductLifecycle;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductMedia;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Controlled Product authority, unregistered in the production composition. */
public final class ProductPublicationOperations {
    public record Command(UUID operation, Scope scope, String correlation) {
        public Command {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(scope);
            Objects.requireNonNull(scope.product());
            Objects.requireNonNull(scope.revision());
            if (correlation == null || !correlation.matches("[A-Za-z0-9._-]{1,128}")) {
                throw new IllegalArgumentException("Invalid Product operation correlation");
            }
        }
    }

    public record Grant(UUID actor, boolean requiresIndependentApproval, UUID approver) {
        public Grant {
            Objects.requireNonNull(actor);
        }

        boolean eligible() {
            return (approver == null || !actor.equals(approver)) && (!requiresIndependentApproval || approver != null);
        }
    }

    /** Resolves trusted current authority and evidence for this action and exact scope. */
    public interface Authority {
        Grant authorize(Command command, Action action, UUID target);
        Snapshot acceptance(Command command);
    }

    public enum Mutation { COMMITTED, DENIED, CONFLICT, UNRESOLVED }
    public enum Observation { COMMITTED, ABSENT, INVALIDATED_OR_WITHDRAWN, CONFLICT, UNAVAILABLE }

    public record VisibilityEpoch(long generation, long acceptanceEpoch) {}

    public record Visibility(ProductVisibilityReadiness outcome, List<ProductMedia> media, VisibilityEpoch epoch) {
        public Visibility {
            Objects.requireNonNull(outcome);
            media = List.copyOf(media);
        }

        public Visibility(ProductVisibilityReadiness outcome, List<ProductMedia> media) {
            this(outcome, media, null);
        }

        public Visibility(ProductVisibilityReadiness outcome) {
            this(outcome, List.of());
        }
    }

    private final ProductPersistencePort products;
    private final ProductPublicationOperationStore store;
    private final AssessProductPublicationReadiness readiness;
    private final Authority authority;
    private final TransactionOperations transactions;

    public ProductPublicationOperations(ProductPersistencePort products, ProductPublicationOperationStore store,
            AssessProductPublicationReadiness readiness, Authority authority, TransactionOperations transactions) {
        this.products = Objects.requireNonNull(products);
        this.store = Objects.requireNonNull(store);
        this.readiness = Objects.requireNonNull(readiness);
        this.authority = Objects.requireNonNull(authority);
        this.transactions = Objects.requireNonNull(transactions);
    }

    public Mutation accept(Command command) {
        return mutate(command, Action.ACCEPT, null);
    }

    public Mutation publish(Command command, UUID acceptance) {
        return mutate(command, Action.PUBLISH, Objects.requireNonNull(acceptance));
    }

    public Mutation invalidate(Command command, UUID acceptance) {
        return mutate(command, Action.INVALIDATE, Objects.requireNonNull(acceptance));
    }

    public Mutation withdraw(Command command, UUID acceptance) {
        return mutate(command, Action.WITHDRAW, Objects.requireNonNull(acceptance));
    }

    /** Governed unpublication returns the Product to DRAFT state, enabling new acceptance cycles. */
    public Mutation unpublish(Command command, UUID acceptance) {
        return mutate(command, Action.UNPUBLISH, Objects.requireNonNull(acceptance));
    }

    /** Renews acceptance epoch at the same revision without content change. Requires DRAFT lifecycle. */
    public Mutation renewEpoch(Command command, UUID precedingAcceptance) {
        return mutate(command, Action.RENEW_EPOCH, Objects.requireNonNull(precedingAcceptance));
    }

    private Mutation mutate(Command command, Action action, UUID target) {
        requireOwnTransaction();
        try {
            return Objects.requireNonNull(transactions.execute(status -> {
                products.lockSearchCoverageWitness();
                Scope scope = command.scope();
                PublicationState state = store.lock(scope.product()).orElse(null);
                if (state == null) return Mutation.DENIED;
                long generation = state.generation();
                long epoch = state.acceptanceEpoch();
                var prior = store.operation(command.operation());
                if (prior.isPresent()) return Mutation.CONFLICT;

                Product product = products.load(scope.product()).orElseThrow();
                if (!product.revision().equals(scope.revision())) return Mutation.CONFLICT;
                Grant grant = authority.authorize(command, action, target);
                if (grant == null || !grant.eligible()) return Mutation.DENIED;

                if (action == Action.ACCEPT) {
                    Snapshot snapshot = authority.acceptance(command);
                    if (!eligible(product, scope, snapshot, ProductLifecycle.DRAFT, epoch)) return Mutation.DENIED;
                    if (store.find(scope, generation, epoch, Action.ACCEPT).isPresent()) return Mutation.CONFLICT;
                    // Record Product-owned rights acceptance references for withdrawal ordering
                    store.append(new Entry(command.operation(), scope, generation, epoch, action, grant.actor(),
                            grant.approver(), grant.requiresIndependentApproval(), command.correlation(), snapshot, target));
                    for (var rights : snapshot.usageRightsAcceptances()) {
                        store.recordRightsAcceptance(new RightsAcceptanceRef(
                                rights.evidenceId(), scope.product(), scope.revision(),
                                rights.subject().mediaAssociationId(), command.operation()));
                    }
                    return Mutation.COMMITTED;
                } else if (action == Action.RENEW_EPOCH) {
                    Entry preceding = store.operation(target).orElse(null);
                    if (product.lifecycle() != ProductLifecycle.DRAFT || preceding == null
                            || preceding.action() != Action.ACCEPT || !preceding.scope().equals(scope)
                            || preceding.acceptanceEpoch() != epoch || !store.invalidated(target)) {
                        return Mutation.DENIED;
                    }
                    store.append(new Entry(command.operation(), scope, generation, epoch, action, grant.actor(),
                            grant.approver(), grant.requiresIndependentApproval(), command.correlation(), null, target));
                    return Mutation.COMMITTED;
                } else {
                    Entry accepted = store.operation(target).orElse(null);
                    if (accepted == null || accepted.action() != Action.ACCEPT
                            || !accepted.scope().equals(scope)) return Mutation.DENIED;
                    // UNPUBLISH doesn't require the acceptance to still be valid - we're reverting to DRAFT
                    // to enable a new acceptance cycle, typically after withdrawal
                    if (action != Action.UNPUBLISH && store.invalidated(target)) return Mutation.DENIED;
                    if (action == Action.PUBLISH) {
                        if (accepted.generation() != generation || accepted.acceptanceEpoch() != epoch
                                || !eligible(product, scope, accepted.evidence(), ProductLifecycle.DRAFT, epoch)) {
                            return Mutation.DENIED;
                        }
                        if (!(PublishProduct.transition(products, product) instanceof PublishProduct.Published)) {
                            return Mutation.CONFLICT;
                        }
                        state = store.lock(scope.product()).orElseThrow();
                        generation = state.generation();
                        epoch = state.acceptanceEpoch();
                    } else if (action == Action.UNPUBLISH) {
                        if (product.lifecycle() != ProductLifecycle.PUBLISHED) return Mutation.DENIED;
                        // UNPUBLISH will transition back to DRAFT at database trigger level
                    } else if (accepted.generation() != generation && store.find(scope, generation, epoch, Action.PUBLISH)
                            .filter(publication -> target.equals(publication.target())).isEmpty()) {
                        return Mutation.DENIED;
                    }
                }
                store.append(new Entry(command.operation(), scope, generation, epoch, action, grant.actor(), grant.approver(),
                        grant.requiresIndependentApproval(), command.correlation(), null, target));
                return Mutation.COMMITTED;
            }));
        } catch (DataAccessException | TransactionException uncertain) {
            return Mutation.UNRESOLVED;
        }
    }

    /** Observe the exact operation and effect after the original transaction has completed. */
    public Observation observe(Command command, Action action, UUID target) {
        requireOwnTransaction();
        try {
            return Objects.requireNonNull(transactions.execute(status -> {
                store.lock(command.scope().product());
                Entry entry = store.operation(command.operation()).orElse(null);
                if (entry == null) return Observation.ABSENT;
                if (!entry.scope().equals(command.scope()) || entry.action() != action
                        || !Objects.equals(entry.target(), target) || !entry.correlation().equals(command.correlation())) {
                    return Observation.CONFLICT;
                }
                UUID acceptance = action == Action.ACCEPT ? entry.operation() : entry.target();
                return (action == Action.ACCEPT || action == Action.PUBLISH) && store.invalidated(acceptance)
                        ? Observation.INVALIDATED_OR_WITHDRAWN : Observation.COMMITTED;
            }));
        } catch (DataAccessException | TransactionException unavailable) {
            return Observation.UNAVAILABLE;
        }
    }

    /**
     * Holds parent row locks in Catalogue identity order until all selected entries are verified.
     * The transaction is the response authorization boundary, before serialization or transmission.
     */
    public List<Visibility> authorizeVisibility(List<Product> candidates) {
        requireOwnTransaction();
        var requested = List.copyOf(candidates);
        try {
            return Objects.requireNonNull(transactions.execute(status -> requested.stream().map(this::visibility).toList()));
        } catch (RuntimeException unavailable) {
            return requested.stream().map(ignored -> new Visibility(ProductVisibilityReadiness.AUTHORITY_UNAVAILABLE)).toList();
        }
    }

    /**
     * Traverse and authorize in one Product transaction. Publication and supporting
     * withdrawal update the parent tuple (V20). A newer tuple conflicts with locking it
     * from this repeatable-read snapshot. Membership, including newly published Products,
     * is evaluated as of the same snapshot, rather than refreshed independently.
     */
    public Optional<List<ReadSearchableProducts.ProductDescription>> readSearchableProducts(
            BooleanSupplier configureBudget, BooleanSupplier withinBudget, Predicate<List<ProductId>> descriptionsFit) {
        return readSearchableProducts(configureBudget, withinBudget, descriptionsFit, false);
    }

    public Optional<List<ReadSearchableProducts.ProductDescription>> readSearchableProducts(
            BooleanSupplier configureBudget, BooleanSupplier withinBudget, Predicate<List<ProductId>> descriptionsFit,
            boolean includeVariants) {
        return readSearchSnapshot(configureBudget, withinBudget, descriptionsFit, includeVariants, false)
                .map(SearchSnapshot::products);
    }

    private record SearchSnapshot(List<ReadSearchableProducts.ProductDescription> products, CoverageWitness witness) { }

    public static final class PriceSearchObservation {
        private final ProductPublicationOperations owner;
        private final UUID request;
        private final long deadline;
        private final SearchSnapshot snapshot;

        private PriceSearchObservation(ProductPublicationOperations owner, UUID request, long deadline,
                SearchSnapshot snapshot) {
            this.owner = owner;
            this.request = request;
            this.deadline = deadline;
            this.snapshot = snapshot;
        }

        public List<ReadSearchableProducts.ProductDescription> products() {
            return snapshot.products();
        }
    }

    public Optional<PriceSearchObservation> observePriceSearch(UUID request, long deadline, BooleanSupplier configureBudget,
            BooleanSupplier withinBudget, Predicate<List<ProductId>> descriptionsFit) {
        Objects.requireNonNull(request);
        return readSearchSnapshot(configureBudget, withinBudget, descriptionsFit, true, true)
                .map(snapshot -> new PriceSearchObservation(this, request, deadline, snapshot));
    }

    public boolean verifyPriceSearch(PriceSearchObservation observed, UUID request, long deadline,
            BooleanSupplier configureBudget, BooleanSupplier withinBudget) {
        requireOwnTransaction();
        if (observed == null || observed.owner != this || !observed.request.equals(request)
                || observed.deadline != deadline || !withinBudget.getAsBoolean()) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(transactions.execute(status -> status.isNewTransaction()
                    && TransactionSynchronizationManager.isActualTransactionActive()
                    && configureBudget.getAsBoolean()
                    && products.readSearchCoverageWitness().filter(observed.snapshot.witness()::equals).isPresent()
                    && withinBudget.getAsBoolean()));
        } catch (TransactionException | DataAccessResourceFailureException uncertainCleanup) {
            throw new ReadSearchableProducts.CleanupUnconfirmed();
        } catch (DataAccessException unavailable) {
            return false;
        }
    }

    private Optional<SearchSnapshot> readSearchSnapshot(BooleanSupplier configureBudget, BooleanSupplier withinBudget,
            Predicate<List<ProductId>> descriptionsFit, boolean includeVariants,
            boolean withCoverageWitness) {
        requireOwnTransaction();
        try {
            return Objects.requireNonNull(transactions.execute(status -> {
                if (TransactionSynchronizationManager.getCurrentTransactionIsolationLevel() == null
                        || TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()
                            != TransactionDefinition.ISOLATION_REPEATABLE_READ) {
                    throw new IllegalStateException("Search requires the Product repeatable-read boundary");
                }
                if (!configureBudget.getAsBoolean()) return Optional.empty();
                CoverageWitness witness = null;
                if (withCoverageWitness) {
                    witness = products.readSearchCoverageWitness().orElse(null);
                    if (witness == null) return Optional.empty();
                }
                var candidates = new ArrayList<ProductId>(100);
                for (int limit : new int[] {25, 25, 25, 26}) {
                    if (!withinBudget.getAsBoolean()) return Optional.empty();
                    var after = candidates.isEmpty() ? null : candidates.getLast();
                    var window = products.findCatalogueCandidateIdsAfter(after, limit);
                    if (candidates.size() + window.size() > 100) return Optional.empty();
                    candidates.addAll(window);
                    if (window.size() < limit) break;
                }
                if (!withinBudget.getAsBoolean() || !descriptionsFit.test(List.copyOf(candidates))) {
                    return Optional.empty();
                }
                var batch = includeVariants ? products.loadAllForFilteredSearch(candidates)
                        : Optional.of(products.loadAll(candidates));
                if (batch.isEmpty()) return Optional.empty();
                var aggregates = batch.orElseThrow();
                if (!aggregates.stream().map(Product::id).toList().equals(candidates)) return Optional.empty();

                // Batch visibility authorization - replaces per-product loop with batch queries
                if (!withinBudget.getAsBoolean()) return Optional.empty();
                var batchResult = batchVisibility(aggregates, includeVariants, withinBudget);
                if (batchResult.isEmpty()) return Optional.empty();
                var visibilityMap = batchResult.orElseThrow();

                var visible = new ArrayList<ReadSearchableProducts.ProductDescription>();
                for (Product candidate : aggregates) {
                    if (!withinBudget.getAsBoolean()) return Optional.empty();
                    var content = candidate.content();
                    if ((long) content.name().codePointCount(0, content.name().length())
                            + content.description().codePointCount(0, content.description().length()) > 10_000) {
                        return Optional.empty();
                    }
                    Visibility vis = visibilityMap.get(candidate.id());
                    if (vis == null) {
                        // Should not happen - all products should have visibility result
                        return Optional.empty();
                    }
                    switch (vis.outcome()) {
                        case VISIBLE -> visible.add(new ReadSearchableProducts.ProductDescription(
                                candidate.id().value(), content.name(), content.description(),
                                includeVariants ? candidate.variants().stream().map(variant -> {
                                    var config = variant.configuration();
                                    return new ReadSearchableProducts.VariantAttributes(variant.id().value(), config.family().value(),
                                            config.size() == null ? null : config.size().code(),
                                            config.colour() == null ? null : config.colour().code(),
                                            config.sizeApplicable(), config.colourApplicable());
                                }).toList() : List.of()));
                        case NOT_FOUND, NOT_VISIBLE -> { }
                        case EVIDENCE_UNCONFIRMED, AUTHORITY_UNAVAILABLE -> { return Optional.empty(); }
                        case ERROR -> throw new IllegalStateException("Product visibility failed");
                    }
                }
                return withinBudget.getAsBoolean() ? Optional.of(new SearchSnapshot(List.copyOf(visible), witness)) : Optional.empty();
            }));
        } catch (TransactionException uncertainCompletion) {
            throw new ReadSearchableProducts.CleanupUnconfirmed();
        } catch (DataAccessResourceFailureException uncertainConnection) {
            throw new ReadSearchableProducts.CleanupUnconfirmed();
        } catch (DataAccessException unavailable) {
            return Optional.empty();
        }
    }

    /**
     * Batch visibility authorization for search path performance.
     * Replaces O(N) database queries with O(1) batch queries regardless of product count.
     *
     * Phase A: Lock all products and fetch publication states in one query
     * Phase B: Fetch all PUBLISH entries in one query
     * Phase C: Fetch all acceptance entries in one query
     * Phase D: Check all invalidations in one query
     * Phase E: Batch evidence withdrawal checks (security, rights, bindings)
     *
     * Returns empty if any phase encounters an error that should abort the search.
     */
    private Optional<Map<ProductId, Visibility>> batchVisibility(List<Product> aggregates, boolean reuseSnapshot,
            BooleanSupplier withinBudget) {
        if (aggregates.isEmpty()) return Optional.of(Map.of());

        var result = new LinkedHashMap<ProductId, Visibility>();
        var productIds = aggregates.stream().map(Product::id).toList();

        // Phase A: Lock all products at once and get their publication states
        if (!withinBudget.getAsBoolean()) return Optional.empty();
        Map<ProductId, PublicationState> states = store.lockAll(productIds);

        // Build scopes for published products only
        var scopes = new ArrayList<Scope>();
        var scopeToProduct = new HashMap<Scope, Product>();
        for (Product product : aggregates) {
            PublicationState state = states.get(product.id());
            if (state == null) {
                result.put(product.id(), new Visibility(ProductVisibilityReadiness.NOT_FOUND));
                continue;
            }
            if (product.lifecycle() != ProductLifecycle.PUBLISHED) {
                result.put(product.id(), new Visibility(ProductVisibilityReadiness.NOT_VISIBLE));
                continue;
            }
            Scope scope = new Scope(product.id(), product.revision());
            scopes.add(scope);
            scopeToProduct.put(scope, product);
        }

        if (scopes.isEmpty()) return Optional.of(result);
        if (!withinBudget.getAsBoolean()) return Optional.empty();

        // Phase B: Fetch all PUBLISH entries in one query
        Map<ProductId, Entry> publishEntries = store.findAllPublished(scopes, states);

        // Identify which products need acceptance lookup
        var targetOperationIds = new HashSet<UUID>();
        for (Entry entry : publishEntries.values()) {
            targetOperationIds.add(entry.target());
        }

        if (!withinBudget.getAsBoolean()) return Optional.empty();

        // Phase C: Fetch all acceptance entries in one query
        Map<UUID, Entry> acceptanceEntries = store.operationsAll(targetOperationIds);

        // Identify acceptance IDs to check for invalidation
        var acceptanceIds = new HashSet<UUID>();
        for (Entry acceptance : acceptanceEntries.values()) {
            acceptanceIds.add(acceptance.operation());
        }

        if (!withinBudget.getAsBoolean()) return Optional.empty();

        // Phase D: Check all invalidations in one query
        Set<UUID> invalidatedAcceptances = store.invalidatedAll(acceptanceIds);

        // Collect all evidence IDs for batch withdrawal checks
        var allSecurityEvidenceIds = new HashSet<UUID>();
        var allRightsEvidenceIds = new HashSet<UUID>();
        var allAssociationEvidenceIds = new HashSet<UUID>();
        var productEvidenceMap = new HashMap<Scope, Snapshot>();

        for (Scope scope : scopes) {
            Product product = scopeToProduct.get(scope);
            Entry provenance = publishEntries.get(product.id());
            if (provenance == null) {
                result.put(product.id(), new Visibility(ProductVisibilityReadiness.EVIDENCE_UNCONFIRMED));
                continue;
            }
            Entry acceptance = acceptanceEntries.get(provenance.target());
            if (acceptance == null) {
                result.put(product.id(), new Visibility(ProductVisibilityReadiness.EVIDENCE_UNCONFIRMED));
                continue;
            }
            if (invalidatedAcceptances.contains(acceptance.operation())) {
                result.put(product.id(), new Visibility(ProductVisibilityReadiness.NOT_VISIBLE));
                continue;
            }
            Snapshot evidence = acceptance.evidence();
            PublicationState state = states.get(product.id());
            if (!complete(product, evidence, ProductLifecycle.PUBLISHED, state.acceptanceEpoch())) {
                result.put(product.id(), new Visibility(ProductVisibilityReadiness.AUTHORITY_UNAVAILABLE));
                continue;
            }
            productEvidenceMap.put(scope, evidence);

            // Collect evidence IDs for batch withdrawal check
            for (var security : evidence.securityChecks()) {
                allSecurityEvidenceIds.add(security.evidenceId());
            }
            for (var rights : evidence.usageRightsAcceptances()) {
                allRightsEvidenceIds.add(rights.evidenceId());
            }
            for (var association : evidence.associationAcceptances()) {
                allAssociationEvidenceIds.add(association.evidenceId());
            }
        }

        if (!withinBudget.getAsBoolean()) return Optional.empty();

        // Phase E: Batch evidence withdrawal checks
        Set<UUID> withdrawnSecurityEvidence = store.supportingEvidenceWithdrawnAll(allSecurityEvidenceIds);
        Set<UUID> withdrawnRightsEvidence = store.usageRightsWithdrawnAll(allRightsEvidenceIds);

        // Build binding keys for batch bound media check
        var allBindings = new ArrayList<BindingKey>();
        var subjectsByBinding = new HashMap<BindingKey, MediaSubject>();
        for (var entry : productEvidenceMap.entrySet()) {
            Scope scope = entry.getKey();
            Snapshot evidence = entry.getValue();
            for (var association : evidence.associationAcceptances()) {
                MediaSubject subject = association.subject();
                BindingKey key = new BindingKey(scope.product(), scope.revision(), subject.mediaAssociationId());
                allBindings.add(key);
                subjectsByBinding.put(key, subject);
            }
        }

        if (!withinBudget.getAsBoolean()) return Optional.empty();

        Set<BindingKey> boundBindings = store.boundMediaAll(allBindings, subjectsByBinding);

        // Build withdrawn association evidence (need batch check for association evidence)
        Set<UUID> withdrawnAssociationEvidence = store.supportingEvidenceWithdrawnAll(allAssociationEvidenceIds);

        // Final pass: compute visibility for each product
        for (var entry : productEvidenceMap.entrySet()) {
            Scope scope = entry.getKey();
            ProductId productId = scope.product();
            Snapshot evidence = entry.getValue();
            Product product = scopeToProduct.get(scope);
            PublicationState state = states.get(productId);

            // Compute current media using batch-fetched withdrawal data
            var eligibleMedia = currentMediaBatch(scope, product, evidence,
                    withdrawnSecurityEvidence, withdrawnRightsEvidence, withdrawnAssociationEvidence, boundBindings);

            if (eligibleMedia.stream().noneMatch(media -> media.variantId() == null)) {
                result.put(productId, new Visibility(ProductVisibilityReadiness.NOT_VISIBLE));
                continue;
            }
            result.put(productId, new Visibility(ProductVisibilityReadiness.VISIBLE, eligibleMedia,
                    new VisibilityEpoch(state.generation(), state.acceptanceEpoch())));
        }

        return Optional.of(result);
    }

    /**
     * Compute current media using pre-fetched batch withdrawal data.
     * This is the batch-optimized version of currentMedia().
     */
    private List<ProductMedia> currentMediaBatch(Scope scope, Product product, Snapshot evidence,
            Set<UUID> withdrawnSecurityEvidence, Set<UUID> withdrawnRightsEvidence,
            Set<UUID> withdrawnAssociationEvidence, Set<BindingKey> boundBindings) {
        var withdrawnChecks = new HashSet<String>();
        for (var security : evidence.securityChecks()) {
            if (withdrawnSecurityEvidence.contains(security.evidenceId())) {
                withdrawnChecks.add(security.subject().mediaAssociationId());
            }
        }
        var withdrawnRights = new HashSet<String>();
        for (var rights : evidence.usageRightsAcceptances()) {
            if (withdrawnRightsEvidence.contains(rights.evidenceId())) {
                withdrawnRights.add(rights.subject().mediaAssociationId());
            }
        }
        var currentAssociations = new HashSet<String>();
        for (var association : evidence.associationAcceptances()) {
            var subject = association.subject();
            BindingKey key = new BindingKey(scope.product(), scope.revision(), subject.mediaAssociationId());
            if (!withdrawnChecks.contains(subject.mediaAssociationId())
                    && !withdrawnRights.contains(subject.mediaAssociationId())
                    && boundBindings.contains(key)
                    && !withdrawnAssociationEvidence.contains(association.evidenceId())) {
                currentAssociations.add(subject.mediaAssociationId());
            }
        }
        return product.media().stream().filter(media -> currentAssociations.contains(media.id())).toList();
    }

    private Visibility visibility(Product expected) {
        return visibility(expected, false);
    }

    private Visibility visibility(Product expected, boolean reuseSnapshot) {
        PublicationState state = store.lock(expected.id()).orElse(null);
        if (state == null) return new Visibility(ProductVisibilityReadiness.NOT_FOUND);
        long generation = state.generation();
        long epoch = state.acceptanceEpoch();
        // In the filtered repeatable-read path the parent lock rejects concurrent revisions.
        // Reuse the bounded aggregate from that same snapshot rather than reload Variants.
        Product product = reuseSnapshot ? expected : products.load(expected.id()).orElseThrow();
        if (product.lifecycle() != ProductLifecycle.PUBLISHED) {
            return new Visibility(ProductVisibilityReadiness.NOT_VISIBLE);
        }
        if (!product.revision().equals(expected.revision())) {
            return new Visibility(ProductVisibilityReadiness.AUTHORITY_UNAVAILABLE);
        }
        Scope scope = new Scope(product.id(), product.revision());
        Entry provenance = store.find(scope, generation, epoch, Action.PUBLISH).orElse(null);
        if (provenance == null) return new Visibility(ProductVisibilityReadiness.EVIDENCE_UNCONFIRMED);
        Entry acceptance = store.operation(provenance.target()).orElseThrow();
        if (store.invalidated(acceptance.operation())) return new Visibility(ProductVisibilityReadiness.NOT_VISIBLE);
        Snapshot evidence = acceptance.evidence();
        if (!complete(product, evidence, ProductLifecycle.PUBLISHED, epoch)) {
            return new Visibility(ProductVisibilityReadiness.AUTHORITY_UNAVAILABLE);
        }
        var eligibleMedia = currentMedia(scope, product, evidence);
        if (eligibleMedia.stream().noneMatch(media -> media.variantId() == null)) {
            return new Visibility(ProductVisibilityReadiness.NOT_VISIBLE);
        }
        return new Visibility(ProductVisibilityReadiness.VISIBLE, eligibleMedia, new VisibilityEpoch(generation, epoch));
    }

    private List<ProductMedia> currentMedia(Scope scope, Product product, Snapshot evidence) {
        var withdrawnChecks = new HashSet<String>();
        for (var security : evidence.securityChecks()) {
            if (store.supportingEvidenceWithdrawn(security.evidenceId())) {
                withdrawnChecks.add(security.subject().mediaAssociationId());
            }
        }
        // Check independent rights withdrawal
        var withdrawnRights = new HashSet<String>();
        for (var rights : evidence.usageRightsAcceptances()) {
            if (store.usageRightsWithdrawn(rights.evidenceId())) {
                withdrawnRights.add(rights.subject().mediaAssociationId());
            }
        }
        var currentAssociations = new HashSet<String>();
        for (var association : evidence.associationAcceptances()) {
            var subject = association.subject();
            if (!withdrawnChecks.contains(subject.mediaAssociationId())
                    && !withdrawnRights.contains(subject.mediaAssociationId())
                    && store.boundMedia(scope, subject)
                    && !store.supportingEvidenceWithdrawn(association.evidenceId())) {
                currentAssociations.add(subject.mediaAssociationId());
            }
        }
        return product.media().stream().filter(media -> currentAssociations.contains(media.id())).toList();
    }

    private boolean eligible(Product product, Scope scope, Snapshot snapshot, ProductLifecycle lifecycle, long epoch) {
        return complete(product, snapshot, lifecycle, epoch)
                && currentMedia(scope, product, snapshot).size() == snapshot.associationAcceptances().size();
    }

    private boolean complete(Product product, Snapshot snapshot, ProductLifecycle lifecycle, long epoch) {
        if (snapshot == null || snapshot.availability() != Availability.AVAILABLE
                || !snapshot.invalidations().isEmpty() || snapshot.contentAcceptances().size() != 1) return false;

        var selected = new HashSet<String>();
        snapshot.associationAcceptances().forEach(item -> selected.add(item.subject().mediaAssociationId()));
        var media = product.media().stream()
                .filter(item -> epoch == 0 || item.variantId() == null || selected.contains(item.id())).toList();
        if (snapshot.associationAcceptances().size() != media.size()
                || snapshot.usageRightsAcceptances().size() != media.size()
                || snapshot.securityChecks().size() != media.size()
                || readiness.evaluate(product, snapshot, lifecycle, media).outcome() != Outcome.READY) return false;

        Set<UUID> ids = new HashSet<>();
        var evidenceIds = Stream.of(snapshot.contentAcceptances().stream().map(e -> e.evidenceId()),
                snapshot.associationAcceptances().stream().map(e -> e.evidenceId()),
                snapshot.usageRightsAcceptances().stream().map(e -> e.evidenceId()),
                snapshot.securityChecks().stream().map(e -> e.evidenceId())).flatMap(stream -> stream);
        return evidenceIds.allMatch(ids::add);
    }

    private static void requireOwnTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Product publication must own its transaction boundary");
        }
    }
}
