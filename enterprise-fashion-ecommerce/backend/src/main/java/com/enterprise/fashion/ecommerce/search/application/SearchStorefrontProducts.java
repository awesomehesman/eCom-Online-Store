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

import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.*;

public final class SearchStorefrontProducts {
    public sealed interface Result permits Page, Failure {}
    public enum Failure implements Result { INVALID, RESTART, UNAVAILABLE, ERROR }
    public record Match(String productId, String name) {}
    public enum Phase { PRODUCT_A, PRICING_B, PRODUCT_C, PRICING_D, MATCHING_SORTING, CURSOR, ENCODING }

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
    private final Measurements measurements;
    private final SearchCursorCodec cursors = new SearchCursorCodec();

    public SearchStorefrontProducts(SearchableProductSource source) { this(source, null, (phase, elapsed) -> { }); }

    public SearchStorefrontProducts(SearchableProductSource source, SearchBasePriceEvidence prices) {
        this(source, prices, (phase, elapsed) -> { });
    }

    public SearchStorefrontProducts(SearchableProductSource source, SearchBasePriceEvidence prices, Measurements measurements) {
        this.source = source;
        this.prices = prices;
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
        List<String> terms;
        SearchCursorCodec.Cursor continuation;
        PriceSearchBounds bounds;
        if (pageSize < 1 || pageSize > 50) return Failure.INVALID;
        boolean filtered = size != null || colour != null;
        String effectiveSort = sort == null ? "product-id-asc" : sort;
        if ((!effectiveSort.equals("product-id-asc") && !effectiveSort.equals("name-asc"))
                || (colour != null && !colour.equals("BLACK"))
                || (size != null && !size.matches(
                        "Apparel:(XS|S|M|L|XL|XXL|XXXL)|Footwear:UK:([3-9](\\.5)?|1[0-2](\\.5)?|13)|Accessories:ONE_SIZE"))) {
            return Failure.INVALID;
        }
        try {
            bounds = PriceSearchBounds.parse(minPrice, maxPrice, currency);
            if ((bounds != null && prices == null) || (query == null && !filtered && bounds == null)) {
                return Failure.INVALID;
            }
            terms = query == null ? List.of() : normalizer.terms(query);
            long cursorStart = System.nanoTime();
            continuation = cursors.decode(cursor);
            measure(Phase.CURSOR, cursorStart);
        } catch (IllegalArgumentException invalid) {
            return Failure.INVALID;
        }
        int version = bounds != null ? 3 : (filtered || effectiveSort.equals("name-asc") ? 2 : 1);
        try {
            if (expired(deadlineNanos)) return Failure.UNAVAILABLE;
            SearchableProductSource.PriceObservation priceObservation = null;
            List<SearchableProductSource.ProductDescription> items;
            if (bounds == null) {
                var observed = source.read(deadlineNanos, filtered);
                if (observed.isEmpty() || expired(deadlineNanos)) return Failure.UNAVAILABLE;
                items = observed.orElseThrow();
            } else {
                long started = System.nanoTime();
                var observation = source.observePrice(UUID.randomUUID(), deadlineNanos);
                measure(Phase.PRODUCT_A, started);
                if (observation.isEmpty() || expired(deadlineNanos)) return Failure.UNAVAILABLE;
                priceObservation = observation.orElseThrow();
                items = priceObservation.products();
                if (!validPriceCandidates(items)) return Failure.UNAVAILABLE;
            }
            long matching = System.nanoTime();
            var matches = new ArrayList<Match>();
            var subjectsByMatch = new LinkedHashMap<Match, List<Reference>>();
            boolean sortByName = effectiveSort.equals("name-asc");
            var nameKeys = new HashMap<String, byte[]>();
            for (var item : items) {
                if (expired(deadlineNanos)) return Failure.UNAVAILABLE;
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
                if (!resolvePrices(priceObservation, subjectsByMatch, bounds, matches, deadlineNanos)) {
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
                default -> cursors.priceMarker(terms, size, colour, bounds.canonicalMinimum(),
                        bounds.canonicalMaximum(), effectiveSort, pageSize, matches);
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

    private boolean resolvePrices(SearchableProductSource.PriceObservation observation,
            LinkedHashMap<Match, List<Reference>> candidates, PriceSearchBounds bounds, List<Match> matches, long deadline) {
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

    private Batch priceBatch(List<Reference> subjects, SearchPriceAccounting accounting, Phase phase, long deadline) {
        if (expired(deadline) || !accounting.reserve()) return null;
        long started = System.nanoTime();
        var result = prices.observeReferences(subjects, deadline);
        measure(phase, started);
        if (result == null) return null;
        return switch (result) {
            case CleanupUnconfirmed ignored -> throw new SearchableProductSource.CleanupUnconfirmed();
            case InvalidRequest ignored -> null;
            case Unavailable ignored -> null;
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
