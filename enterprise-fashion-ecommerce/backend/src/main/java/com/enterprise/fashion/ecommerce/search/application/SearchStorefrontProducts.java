package com.enterprise.fashion.ecommerce.search.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.category.application.api.SearchCategoryEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.Accounting;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.Reference;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.Batch;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.Current;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.Missing;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.Withdrawn;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.Unresolved;

public final class SearchStorefrontProducts {
    public sealed interface Result permits Page, Failure {}
    public enum Failure implements Result { INVALID, RESTART, UNAVAILABLE, ERROR }
    public record Match(String productId, String name) {}
    public enum Phase { CATEGORY_PRE, PRODUCT_A, PRICING_B, PRODUCT_C, PRICING_D, CATEGORY_POST, MATCHING_SORTING, CURSOR, ENCODING }

    @FunctionalInterface
    public interface Measurements {
        void phase(Phase phase, long elapsedNanos);
        default void workload(Accounting accounting) { }
    }
    public record Page(List<Match> items, int pageSize, String nextCursor,
            String source, String coverage, String currentness) implements Result {
        @Override public String toString() { return "SearchPage[redacted]"; }
    }

    private static final Comparator<Match> ORDER = (a, b) -> Arrays.compareUnsigned(
            a.productId().getBytes(StandardCharsets.UTF_8), b.productId().getBytes(StandardCharsets.UTF_8));
    private final SearchQueryNormalizer normalizer = new SearchQueryNormalizer();
    private final SearchableProductSource source;
    private final SearchBasePriceEvidence prices;
    private final SearchCategoryEvidence categories;
    private final Measurements measurements;
    private final SearchCursorCodec cursors = new SearchCursorCodec();

    public SearchStorefrontProducts(SearchableProductSource source) {
        this(source, null, null, (phase, elapsed) -> { });
    }

    public SearchStorefrontProducts(SearchableProductSource source, SearchBasePriceEvidence prices) {
        this(source, prices, null, (phase, elapsed) -> { });
    }

    public SearchStorefrontProducts(SearchableProductSource source, SearchBasePriceEvidence prices, Measurements measurements) {
        this(source, prices, null, measurements);
    }

    public SearchStorefrontProducts(SearchableProductSource source, SearchBasePriceEvidence prices,
            SearchCategoryEvidence categories, Measurements measurements) {
        this.source = source;
        this.prices = prices;
        this.categories = categories;
        this.measurements = java.util.Objects.requireNonNull(measurements);
    }

    public void measure(Phase phase, long start) {
        try {
            measurements.phase(phase, System.nanoTime() - start);
        } catch (RuntimeException ignored) {
            // Metrics cannot alter the selected Search outcome.
        }
    }

    public Result search(String query, int pageSize, String cursor, long deadlineNanos) {
        return search(query, null, null, null, pageSize, cursor, deadlineNanos);
    }

    public Result search(String query, String size, String colour, String sort,
            int pageSize, String cursor, long deadlineNanos) {
        return search(query, size, colour, sort, null, null, null, pageSize, cursor, deadlineNanos);
    }

    public Result search(String query, String size, String colour, String sort, String minPrice, String maxPrice,
            String currency, int pageSize, String cursor, long deadlineNanos) {
        return search(query, size, colour, sort, minPrice, maxPrice, currency, null, pageSize, cursor, deadlineNanos);
    }

    public Result search(String query, String size, String colour, String sort, String minPrice, String maxPrice,
            String currency, String categoryId, int pageSize, String cursor, long deadlineNanos) {
        List<String> terms;
        SearchCursorCodec.Cursor continuation;
        PriceSearchBounds bounds;
        UUID parsedCategoryId = null;
        if (pageSize < 1 || pageSize > 50) return Failure.INVALID;
        boolean filtered = size != null || colour != null;
        boolean categoryFiltered = categoryId != null;
        String effectiveSort = sort == null ? "product-id-asc" : sort;
        if ((!effectiveSort.equals("product-id-asc") && !effectiveSort.equals("name-asc"))
                || (colour != null && !colour.equals("BLACK"))
                || (size != null && !size.matches(
                        "Apparel:(XS|S|M|L|XL|XXL|XXXL)|Footwear:UK:([3-9](\\.5)?|1[0-2](\\.5)?|13)|Accessories:ONE_SIZE"))) {
            return Failure.INVALID;
        }
        // Validate categoryId format if present
        if (categoryFiltered) {
            if (categories == null) return Failure.INVALID;
            try {
                parsedCategoryId = UUID.fromString(categoryId);
                if (!parsedCategoryId.toString().equals(categoryId)
                        || parsedCategoryId.version() != 4 || parsedCategoryId.variant() != 2) {
                    return Failure.INVALID;
                }
            } catch (IllegalArgumentException invalid) {
                return Failure.INVALID;
            }
        }
        try {
            bounds = PriceSearchBounds.parse(minPrice, maxPrice, currency);
            if ((bounds != null && prices == null)
                    || (query == null && !filtered && bounds == null && !categoryFiltered)) {
                return Failure.INVALID;
            }
            terms = query == null ? List.of() : normalizer.terms(query);
            long cursorStart = System.nanoTime();
            continuation = cursors.decode(cursor);
            measure(Phase.CURSOR, cursorStart);
            // Reject v4 cursor when no category filter is provided (future version unknown to this request type)
            if (continuation != null && continuation.version() == 4 && !categoryFiltered) {
                return Failure.INVALID;
            }
        } catch (IllegalArgumentException invalid) {
            return Failure.INVALID;
        }
        // Version selection: 4 for category, 3 for price, 2 for filtered/sorted, 1 for basic
        int version = categoryFiltered ? 4 : (bounds != null ? 3 : (filtered || effectiveSort.equals("name-asc") ? 2 : 1));
        try {
            if (expired(deadlineNanos)) return Failure.UNAVAILABLE;

            // Category-filtered search uses owner observation for membership evidence
            SearchCategoryEvidence.Batch categoryBefore = null;
            SearchCategoryAccounting categoryAccounting = null;
            long categoryNavRevision = 0;
            SearchableProductSource.PriceObservation priceObservation = null;
            List<SearchableProductSource.ProductDescription> items;

            if (bounds == null && !categoryFiltered) {
                // Basic or filtered search without Price or Category
                var observed = source.read(deadlineNanos, filtered);
                if (observed.isEmpty() || expired(deadlineNanos)) return Failure.UNAVAILABLE;
                items = observed.orElseThrow();
            } else {
                // Price-filtered or Category-filtered search requires observePrice source
                long started = System.nanoTime();
                var observation = source.observePrice(UUID.randomUUID(), deadlineNanos);
                measure(Phase.PRODUCT_A, started);
                if (observation.isEmpty() || expired(deadlineNanos)) return Failure.UNAVAILABLE;
                priceObservation = observation.orElseThrow();
                items = priceObservation.products();
                if (!validPriceCandidates(items)) return Failure.UNAVAILABLE;

                // Category PRE-observation: observe membership before filtering
                if (categoryFiltered) {
                    categoryAccounting = new SearchCategoryAccounting(parsedCategoryId,
                            items.stream().map(SearchableProductSource.ProductDescription::productId).toList());
                    var categoryResult = categoryBatch(categoryAccounting, Phase.CATEGORY_PRE, deadlineNanos);
                    if (categoryResult instanceof SearchCategoryEvidence.Batch batch) {
                        // Category must be ENABLED for discovery
                        if (!batch.navigation().eligibleForDiscovery()) {
                            return Failure.INVALID;
                        }
                        categoryBefore = batch;
                        categoryNavRevision = batch.navigation().revision();
                    } else {
                        return switch (categoryResult) {
                            case SearchCategoryEvidence.InvalidRequest ignored -> Failure.INVALID;
                            case SearchCategoryEvidence.Denied ignored -> Failure.INVALID;
                            case SearchCategoryEvidence.Unavailable ignored -> Failure.UNAVAILABLE;
                            case SearchCategoryEvidence.CleanupUnconfirmed ignored -> throw new SearchableProductSource.CleanupUnconfirmed();
                            default -> Failure.UNAVAILABLE;
                        };
                    }
                }
            }

            long matching = System.nanoTime();
            var matches = new ArrayList<Match>();
            var subjectsByMatch = new LinkedHashMap<Match, List<Reference>>();
            boolean sortByName = effectiveSort.equals("name-asc");
            var nameKeys = new HashMap<String, byte[]>();

            // Build a lookup for Category membership if filtering
            var categoryMemberSet = new HashSet<String>();
            if (categoryFiltered && categoryBefore != null) {
                for (var membership : categoryBefore.memberships()) {
                    if (membership.memberOf(parsedCategoryId)) {
                        categoryMemberSet.add(membership.productId());
                    }
                }
            }

            for (var item : items) {
                if (expired(deadlineNanos)) return Failure.UNAVAILABLE;

                // Apply Category filter: skip products not in the Category
                if (categoryFiltered && !categoryMemberSet.contains(item.productId())) continue;

                // Apply Size/Colour filter for non-Price flows
                if (filtered && bounds == null && item.variants().stream()
                        .noneMatch(variant -> matchesAttributes(variant, size, colour))) continue;

                String name = normalizer.normalize(item.name());
                String description = normalizer.normalize(item.description());
                if (terms.stream().allMatch(term -> name.contains(term) || description.contains(term))) {
                    var match = new Match(item.productId(), item.name());
                    if (bounds == null) {
                        matches.add(match);
                    } else {
                        var subjects = item.variants().stream().filter(variant -> matchesAttributes(variant, size, colour))
                                .map(variant -> new Reference(item.productId(), variant.variantId())).toList();
                        subjectsByMatch.put(match, subjects);
                    }
                    if (sortByName) nameKeys.put(item.productId(), name.getBytes(StandardCharsets.UTF_8));
                }
            }

            if (bounds != null) {
                measure(Phase.MATCHING_SORTING, matching);
                if (!resolvePrices(priceObservation, subjectsByMatch, bounds, matches, categoryFiltered,
                        categoryAccounting, categoryBefore, deadlineNanos)) {
                    return Failure.UNAVAILABLE;
                }
                matching = System.nanoTime();
            } else if (categoryFiltered && priceObservation != null) {
                // Category-only filtering (no Price): revalidate Category after Product C
                measure(Phase.MATCHING_SORTING, matching);
                long started = System.nanoTime();
                boolean current = priceObservation.current().getAsBoolean();
                measure(Phase.PRODUCT_C, started);
                if (!current || expired(deadlineNanos)) return Failure.UNAVAILABLE;

                // Category POST-observation: revalidate membership
                var categoryAfter = categoryBatch(categoryAccounting, Phase.CATEGORY_POST, deadlineNanos);
                if (categoryAfter instanceof SearchCategoryEvidence.CleanupUnconfirmed) {
                    throw new SearchableProductSource.CleanupUnconfirmed();
                }
                if (!(categoryAfter instanceof SearchCategoryEvidence.Batch after)) return Failure.UNAVAILABLE;
                if (!SearchCategoryAccounting.navigationMatches(categoryBefore, after)
                        || !SearchCategoryAccounting.membershipsMatch(categoryBefore, after)) {
                    return Failure.UNAVAILABLE;
                }
                matching = System.nanoTime();
            }

            matches.sort(sortByName
                    ? Comparator.comparing((Match match) -> nameKeys.get(match.productId()),
                            Arrays::compareUnsigned).thenComparing(ORDER)
                    : ORDER);
            measure(Phase.MATCHING_SORTING, matching);

            long cursorStart = System.nanoTime();
            byte[] marker = switch (version) {
                case 1 -> cursors.marker(terms, pageSize, matches);
                case 2 -> cursors.filteredMarker(terms, size, colour, effectiveSort, pageSize, matches);
                case 3 -> cursors.priceMarker(terms, size, colour, bounds.canonicalMinimum(),
                        bounds.canonicalMaximum(), effectiveSort, pageSize, matches);
                case 4 -> bounds != null
                        ? cursors.categoryPriceMarker(terms, size, colour, categoryId, categoryNavRevision,
                                bounds.canonicalMinimum(), bounds.canonicalMaximum(), effectiveSort, pageSize, matches)
                        : cursors.categoryMarker(terms, size, colour, categoryId, categoryNavRevision,
                                effectiveSort, pageSize, matches);
                default -> throw new IllegalStateException("Unknown cursor version");
            };
            int start = 0;
            if (continuation != null) {
                if (continuation.version() != version || !MessageDigest.isEqual(marker, continuation.marker())) return Failure.RESTART;
                while (start < matches.size() && !matches.get(start).productId().equals(continuation.anchor())) start++;
                if (start == matches.size()) return Failure.RESTART;
                start++;
            }
            int end = Math.min(start + pageSize, matches.size());
            String next = end < matches.size() ? cursors.encode(version, matches.get(end - 1).productId(), marker) : null;
            measure(Phase.CURSOR, cursorStart);
            return expired(deadlineNanos) ? Failure.UNAVAILABLE : new Page(List.copyOf(matches.subList(start, end)),
                    pageSize, next, "PRODUCT", "COMPLETE", "REVALIDATED_FOR_RESPONSE");
        } catch (SearchableProductSource.CleanupUnconfirmed uncertain) {
            throw uncertain;
        } catch (RuntimeException unexpected) {
            return Failure.ERROR;
        }
    }

    /**
     * Resolves prices with optional Category revalidation.
     */
    private boolean resolvePrices(SearchableProductSource.PriceObservation observation,
            LinkedHashMap<Match, List<Reference>> candidates, PriceSearchBounds bounds, List<Match> matches,
            boolean categoryFiltered, SearchCategoryAccounting categoryAccounting,
            SearchCategoryEvidence.Batch categoryBefore, long deadline) {
        var subjects = candidates.values().stream().flatMap(List::stream).toList();
        var accounting = new SearchPriceAccounting(subjects);
        Batch before = null;
        if (!subjects.isEmpty()) {
            before = priceBatch(subjects, accounting, Phase.PRICING_B, deadline);
            if (before == null) return false;
        }
        if (expired(deadline)) return false;
        long started = System.nanoTime();
        boolean current = observation.current().getAsBoolean();
        measure(Phase.PRODUCT_C, started);
        if (!current || expired(deadline)) return false;

        // Category POST-observation: revalidate between Product C and Pricing D
        if (categoryFiltered) {
            var categoryAfter = categoryBatch(categoryAccounting, Phase.CATEGORY_POST, deadline);
            if (categoryAfter instanceof SearchCategoryEvidence.CleanupUnconfirmed) {
                throw new SearchableProductSource.CleanupUnconfirmed();
            }
            if (!(categoryAfter instanceof SearchCategoryEvidence.Batch after)) return false;
            if (!SearchCategoryAccounting.navigationMatches(categoryBefore, after)
                    || !SearchCategoryAccounting.membershipsMatch(categoryBefore, after)) {
                return false;
            }
            if (expired(deadline)) return false;
        }

        if (subjects.isEmpty()) return true;
        Batch after = priceBatch(subjects, accounting, Phase.PRICING_D, deadline);
        if (after == null || !before.entries().equals(after.entries()) || expired(deadline)) return false;

        int index = 0;
        started = System.nanoTime();
        for (var candidate : candidates.entrySet()) {
            if (expired(deadline)) return false;
            boolean matched = false;
            boolean unresolved = false;
            for (int subject = 0; subject < candidate.getValue().size(); subject++) {
                switch (after.entries().get(index++).outcome()) {
                    case Current price -> matched |= bounds.includes(price.amount());
                    case Unresolved ignored -> unresolved = true;
                    case Missing ignored -> { }
                    case Withdrawn ignored -> { }
                }
            }
            if (matched) matches.add(candidate.getKey());
            else if (unresolved) return false;
        }
        measure(Phase.MATCHING_SORTING, started);
        return !expired(deadline);
    }

    private SearchCategoryEvidence.Result categoryBatch(SearchCategoryAccounting accounting, Phase phase, long deadline) {
        if (expired(deadline) || !accounting.reserve()) return new SearchCategoryEvidence.Unavailable();
        long started = System.nanoTime();
        var result = categories.observe(accounting.categoryId(), accounting.productIds(), deadline);
        measure(phase, started);
        if (result instanceof SearchCategoryEvidence.Batch batch && (expired(deadline) || !accounting.accept(batch))) {
            return new SearchCategoryEvidence.Unavailable();
        }
        return result;
    }

    private Batch priceBatch(List<Reference> subjects, SearchPriceAccounting accounting, Phase phase, long deadline) {
        if (expired(deadline) || !accounting.reserve()) return null;
        long started = System.nanoTime();
        var result = prices.observeReferences(subjects, deadline);
        measure(phase, started);
        if (result == null) return null;
        return switch (result) {
            case SearchBasePriceEvidence.CleanupUnconfirmed ignored -> throw new SearchableProductSource.CleanupUnconfirmed();
            case SearchBasePriceEvidence.InvalidRequest ignored -> null;
            case SearchBasePriceEvidence.Unavailable ignored -> null;
            case Batch batch -> {
                if (expired(deadline) || !accounting.accept(batch)) yield null;
                try {
                    measurements.workload(batch.accounting());
                } catch (RuntimeException ignored) {
                    // Keep diagnostic failures outside the result boundary.
                }
                yield batch;
            }
        };
    }

    private static boolean validPriceCandidates(List<SearchableProductSource.ProductDescription> items) {
        if (items.size() > 100) return false;
        var products = new HashSet<String>();
        var variants = new HashSet<String>();
        for (var item : items) {
            if (!canonicalReference(item.productId()) || !products.add(item.productId())
                    || item.variants().size() > 21) return false;
            for (var variant : item.variants()) {
                if (!canonicalReference(variant.variantId()) || !variants.add(variant.variantId())) return false;
            }
        }
        return variants.size() <= 2_100;
    }

    private static final java.util.regex.Pattern REFERENCE = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{1,128}");

    private static boolean canonicalReference(String value) {
        return value != null && REFERENCE.matcher(value).matches();
    }

    private static boolean matchesAttributes(SearchableProductSource.VariantAttributes variant, String size, String colour) {
        return (size == null || variant.sizeApplicable() && size.equals(sizeToken(variant)))
                && (colour == null || variant.colourApplicable() && colour.equals(variant.colour()));
    }

    private static String sizeToken(SearchableProductSource.VariantAttributes variant) {
        return variant.family() + (variant.family().equals("Footwear") ? ":UK:" : ":") + variant.size();
    }

    private boolean expired(long deadlineNanos) {
        return deadlineNanos - System.nanoTime() <= 0 || Thread.currentThread().isInterrupted();
    }
}
