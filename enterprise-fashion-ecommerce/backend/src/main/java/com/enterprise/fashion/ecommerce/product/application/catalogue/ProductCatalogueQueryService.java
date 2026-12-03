package com.enterprise.fashion.ecommerce.product.application.catalogue;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

import com.enterprise.fashion.ecommerce.product.application.catalogue.ProjectProductCatalogueRepresentation.EligibleProductRepresentation;
import com.enterprise.fashion.ecommerce.product.application.persistence.ProductPersistenceService;
import com.enterprise.fashion.ecommerce.product.application.usecase.AssessProductVisibilityReadiness;
import com.enterprise.fashion.ecommerce.product.domain.model.Product;
import com.enterprise.fashion.ecommerce.product.application.visibility.ProductVisibilityReadiness;
import com.enterprise.fashion.ecommerce.product.application.usecase.ProductPublicationOperations.Visibility;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductMedia;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductVariantId;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.transaction.CannotCreateTransactionException;

/** Product-backed public Catalogue orchestration. Only VISIBLE exact aggregates are projected. */
public final class ProductCatalogueQueryService {
    public sealed interface ListingResult permits Page, AuthorityUnavailable, QueryError { }

    public record Page(List<ProductCatalogueRepresentation> items, int pageSize,
            ProductIdPage.Cursor nextCursor) implements ListingResult {
        public Page {
            ProductIdPage.validateSize(pageSize);
            items = List.copyOf(items);
            if (items.size() > pageSize || (nextCursor != null && (items.isEmpty()
                    || nextCursor.pageSize() != pageSize
                    || !nextCursor.afterExclusive().value().equals(items.getLast().productId())))) {
                throw new IllegalArgumentException("Invalid Product catalogue page");
            }
        }
    }

    public record AuthorityUnavailable() implements ListingResult { }
    public record QueryError() implements ListingResult { }

    public sealed interface DetailResult permits Found, NotFound, NotVisible,
            DetailAuthorityUnavailable, DetailError { }

    public record Found(ProductCatalogueRepresentation product) implements DetailResult {
        public Found { Objects.requireNonNull(product); }
    }
    public record NotFound() implements DetailResult { }
    public record NotVisible() implements DetailResult { }
    public record DetailAuthorityUnavailable() implements DetailResult { }
    public record DetailError() implements DetailResult { }

    private final ProductPersistenceService products;
    private final AssessProductVisibilityReadiness readiness;
    private final ProjectProductCatalogueRepresentation projector;
    private final Function<List<Product>, List<Visibility>> finalAuthorization;

    public ProductCatalogueQueryService(ProductPersistenceService products,
            AssessProductVisibilityReadiness readiness, ProjectProductCatalogueRepresentation projector) {
        this(products, readiness, projector, null);
    }

    /** The controlled composition supplies an ordered, batch response authorization boundary. */
    public ProductCatalogueQueryService(ProductPersistenceService products,
            AssessProductVisibilityReadiness readiness, ProjectProductCatalogueRepresentation projector,
            Function<List<Product>, List<Visibility>> finalAuthorization) {
        this.products = Objects.requireNonNull(products);
        this.readiness = Objects.requireNonNull(readiness);
        this.projector = Objects.requireNonNull(projector);
        this.finalAuthorization = finalAuthorization;
    }

    public DetailResult detail(ProductId id) {
        Objects.requireNonNull(id);
        try {
            Product product = products.load(id).orElse(null);
            if (product == null) return new NotFound();
            var visibility = finalAuthorization == null ? new Visibility(readiness.assess(product), product.media())
                    : finalAuthorization.apply(List.of(product)).getFirst();
            return authorizedDetail(product, visibility);
        } catch (DataAccessResourceFailureException | TransientDataAccessResourceException
                | QueryTimeoutException | CannotCreateTransactionException unavailable) {
            return new DetailAuthorityUnavailable();
        } catch (RuntimeException unexpected) {
            return new DetailError();
        }
    }

    /** Exact ordered Product evidence for an isolated Checkout line. */
    public java.util.Optional<String> checkoutEligibility(ProductId id, ProductVariantId variant) {
        if (finalAuthorization == null) return java.util.Optional.empty();
        Product product = products.load(id).orElse(null);
        if (product == null) return java.util.Optional.empty();
        Visibility current = finalAuthorization.apply(List.of(product)).getFirst();
        if (current.epoch() == null || !(authorizedDetail(product, current) instanceof Found found)
                || found.product().variants().stream().noneMatch(candidate -> candidate.variantId().equals(variant.value()))) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(product.revision().value() + ":" + current.epoch().generation()
                + ":" + current.epoch().acceptanceEpoch());
    }

    CommercialProductDetail.Result commercialDetail(ProductId id, ProductVariantId variant,
            Supplier<CommercialProductDetail.Representation> compose) {
        if (finalAuthorization == null) return new CommercialProductDetail.Result(new NotVisible(), null);
        try {
            Product product = products.load(id).orElse(null);
            if (product == null) return new CommercialProductDetail.Result(new NotFound(), null);
            Visibility before = finalAuthorization.apply(List.of(product)).getFirst();
            DetailResult initial = authorizedDetail(product, before);
            if (!(initial instanceof Found found)) return new CommercialProductDetail.Result(initial, null);
            if (found.product().variants().stream().noneMatch(candidate -> candidate.variantId().equals(variant.value()))) {
                return new CommercialProductDetail.Result(new NotVisible(), null);
            }
            if (before.epoch() == null) {
                return new CommercialProductDetail.Result(new DetailAuthorityUnavailable(), null);
            }
            var facts = compose.get();
            Visibility after = finalAuthorization.apply(List.of(product)).getFirst();
            var decision = authorizedDetail(product, after);
            if (decision instanceof Found && !before.epoch().equals(after.epoch())) {
                return new CommercialProductDetail.Result(new NotVisible(), null);
            }
            return new CommercialProductDetail.Result(decision, decision instanceof Found ? facts : null);
        } catch (DataAccessResourceFailureException | TransientDataAccessResourceException
                | QueryTimeoutException | CannotCreateTransactionException unavailable) {
            return new CommercialProductDetail.Result(new DetailAuthorityUnavailable(), null);
        } catch (RuntimeException unexpected) {
            return new CommercialProductDetail.Result(new DetailError(), null);
        }
    }

    private DetailResult authorizedDetail(Product product, Visibility visibility) {
        return switch (visibility.outcome()) {
            case VISIBLE -> new Found(project(product, visibility.media()));
            case NOT_FOUND, NOT_VISIBLE -> new NotVisible();
            case EVIDENCE_UNCONFIRMED, AUTHORITY_UNAVAILABLE -> new DetailAuthorityUnavailable();
            case ERROR -> new DetailError();
        };
    }

    public ListingResult list(int size) { return list(size, null); }

    public ListingResult list(int size, ProductIdPage.Cursor cursor) {
        ProductIdPage.validateSize(size);
        if (cursor != null && cursor.pageSize() != size) {
            throw new IllegalArgumentException("Incompatible continuation");
        }
        try {
            if (finalAuthorization != null) return controlledPage(size, cursor);
            ProductCatalogueCandidatePage candidates = products.pageCatalogueCandidates(size, cursor);
            var visible = new ArrayList<ProductCatalogueRepresentation>(candidates.products().size());
            for (Product product : candidates.products()) {
                switch (readiness.assess(product)) {
                    case VISIBLE -> visible.add(project(product));
                    case NOT_FOUND, NOT_VISIBLE, EVIDENCE_UNCONFIRMED, AUTHORITY_UNAVAILABLE -> {
                        return new AuthorityUnavailable();
                    }
                    case ERROR -> { return new QueryError(); }
                }
            }
            return new Page(visible, size, candidates.nextCursor());
        } catch (DataAccessResourceFailureException | TransientDataAccessResourceException
                | QueryTimeoutException | CannotCreateTransactionException unavailable) {
            return new AuthorityUnavailable();
        } catch (RuntimeException unexpected) {
            return new QueryError();
        }
    }

    private ListingResult controlledPage(int size, ProductIdPage.Cursor cursor) {
        var inspected = new ArrayList<Product>();
        ProductIdPage.Cursor position = cursor;
        int visible = 0;
        // Bound candidate inspection when confirmed ineligible Products fill the raw windows.
        for (int page = 0; page < 10; page++) {
            var candidates = products.pageCatalogueCandidates(size, position);
            inspected.addAll(candidates.products());
            var outcomes = finalAuthorization.apply(candidates.products());
            for (var result : outcomes) {
                switch (result.outcome()) {
                    case VISIBLE -> visible++;
                    case NOT_FOUND, NOT_VISIBLE -> { }
                    case EVIDENCE_UNCONFIRMED, AUTHORITY_UNAVAILABLE -> { return new AuthorityUnavailable(); }
                    case ERROR -> { return new QueryError(); }
                }
            }
            if (visible > size || candidates.nextCursor() == null) {
                return authorizePage(size, inspected, candidates.nextCursor() == null);
            }
            position = candidates.nextCursor();
        }
        return new AuthorityUnavailable();
    }

    private ListingResult authorizePage(int size, List<Product> inspected, boolean exhausted) {
        var authorized = finalAuthorization.apply(inspected);
        var items = new ArrayList<ProductCatalogueRepresentation>(size);
        ProductId last = null;
        for (int i = 0; i < authorized.size(); i++) {
            var result = authorized.get(i);
            switch (result.outcome()) {
                case VISIBLE -> {
                    if (items.size() == size) return new Page(items, size, new ProductIdPage.Cursor(last, size));
                    Product product = inspected.get(i);
                    items.add(project(product, result.media()));
                    last = product.id();
                }
                case NOT_FOUND, NOT_VISIBLE -> { }
                case EVIDENCE_UNCONFIRMED, AUTHORITY_UNAVAILABLE -> { return new AuthorityUnavailable(); }
                case ERROR -> { return new QueryError(); }
            }
        }
        return exhausted ? new Page(items, size, null) : new AuthorityUnavailable();
    }

    private ProductCatalogueRepresentation project(Product product) {
        return project(product, product.media());
    }

    private ProductCatalogueRepresentation project(Product product, List<ProductMedia> media) {
        return projector.project(new EligibleProductRepresentation(product.id(), product.content(), product.family(),
                product.standard(), product.sizeApplicable(), product.colourApplicable(),
                product.variants(), media));
    }
}
