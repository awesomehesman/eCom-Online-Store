package com.enterprise.fashion.ecommerce.search.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

public final class SearchStorefrontProducts {
    public sealed interface Result permits Page, Failure {}
    public enum Failure implements Result { INVALID, RESTART, UNAVAILABLE, ERROR }
    public record Match(String productId, String name) {}
    public record Page(List<Match> items, int pageSize, String nextCursor,
            String source, String coverage, String currentness) implements Result {
        @Override public String toString() { return "SearchPage[redacted]"; }
    }

    private static final Comparator<Match> ORDER = (a, b) -> Arrays.compareUnsigned(
            a.productId().getBytes(StandardCharsets.UTF_8), b.productId().getBytes(StandardCharsets.UTF_8));
    private final SearchQueryNormalizer normalizer = new SearchQueryNormalizer();
    private final SearchableProductSource source;
    private final SearchCursorCodec cursors = new SearchCursorCodec();

    public SearchStorefrontProducts(SearchableProductSource source) { this.source = source; }

    public Result search(String query, int pageSize, String cursor, long deadlineNanos) {
        return search(query, null, null, null, pageSize, cursor, deadlineNanos);
    }

    public Result search(String query, String size, String colour, String sort,
            int pageSize, String cursor, long deadlineNanos) {
        List<String> terms;
        SearchCursorCodec.Cursor continuation;
        if (pageSize < 1 || pageSize > 50) return Failure.INVALID;
        boolean filtered = size != null || colour != null;
        String effectiveSort = sort == null ? "product-id-asc" : sort;
        if ((!effectiveSort.equals("product-id-asc") && !effectiveSort.equals("name-asc"))
                || (query == null && !filtered) || (colour != null && !colour.equals("BLACK"))
                || (size != null && !size.matches(
                        "Apparel:(XS|S|M|L|XL|XXL|XXXL)|Footwear:UK:([3-9](\\.5)?|1[0-2](\\.5)?|13)|Accessories:ONE_SIZE"))) {
            return Failure.INVALID;
        }
        int version = filtered || effectiveSort.equals("name-asc") ? 2 : 1;
        try {
            terms = query == null ? List.of() : normalizer.terms(query);
            continuation = cursors.decode(cursor);
        } catch (IllegalArgumentException invalid) {
            return Failure.INVALID;
        }
        try {
            if (expired(deadlineNanos)) return Failure.UNAVAILABLE;
            var observed = source.read(deadlineNanos, filtered);
            if (observed.isEmpty() || expired(deadlineNanos)) return Failure.UNAVAILABLE;
            var matches = new java.util.ArrayList<Match>();
            boolean sortByName = effectiveSort.equals("name-asc");
            var nameKeys = new java.util.HashMap<String, byte[]>();
            for (var item : observed.get()) {
                if (expired(deadlineNanos)) return Failure.UNAVAILABLE;
                if (filtered && item.variants().stream().noneMatch(variant ->
                        (size == null || variant.sizeApplicable() && size.equals(sizeToken(variant)))
                        && (colour == null || variant.colourApplicable() && colour.equals(variant.colour())))) {
                    continue;
                }
                String name = normalizer.normalize(item.name());
                String description = normalizer.normalize(item.description());
                if (terms.stream().allMatch(term -> name.contains(term) || description.contains(term))) {
                    matches.add(new Match(item.productId(), item.name()));
                    if (sortByName) nameKeys.put(item.productId(), name.getBytes(StandardCharsets.UTF_8));
                }
            }
            matches.sort(sortByName
                    ? Comparator.comparing((Match match) -> nameKeys.get(match.productId()),
                            Arrays::compareUnsigned).thenComparing(ORDER)
                    : ORDER);
            byte[] marker = version == 1 ? cursors.marker(terms, pageSize, matches)
                    : cursors.filteredMarker(terms, size, colour, effectiveSort, pageSize, matches);
            int start = 0;
            if (continuation != null) {
                if (continuation.version() != version || !MessageDigest.isEqual(marker, continuation.marker())) return Failure.RESTART;
                while (start < matches.size() && !matches.get(start).productId().equals(continuation.anchor())) start++;
                if (start == matches.size()) return Failure.RESTART;
                start++;
            }
            int end = Math.min(start + pageSize, matches.size());
            String next = end < matches.size() ? cursors.encode(version, matches.get(end - 1).productId(), marker) : null;
            return expired(deadlineNanos) ? Failure.UNAVAILABLE : new Page(List.copyOf(matches.subList(start, end)),
                    pageSize, next, "PRODUCT", "COMPLETE", "REVALIDATED_FOR_RESPONSE");
        } catch (SearchableProductSource.CleanupUnconfirmed uncertain) {
            throw uncertain;
        } catch (RuntimeException unexpected) {
            return Failure.ERROR;
        }
    }

    private static String sizeToken(SearchableProductSource.VariantAttributes variant) {
        return variant.family() + (variant.family().equals("Footwear") ? ":UK:" : ":") + variant.size();
    }

    private boolean expired(long deadlineNanos) {
        return deadlineNanos - System.nanoTime() <= 0 || Thread.currentThread().isInterrupted();
    }
}
