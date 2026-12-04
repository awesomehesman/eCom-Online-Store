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
    private final SearchableProductSource source;
    private final SearchQueryNormalizer normalizer = new SearchQueryNormalizer();
    private final SearchCursorCodec cursors = new SearchCursorCodec();

    public SearchStorefrontProducts(SearchableProductSource source) { this.source = source; }

    public Result search(String query, int pageSize, String cursor, long deadlineNanos) {
        List<String> terms;
        SearchCursorCodec.Cursor continuation;
        if (pageSize < 1 || pageSize > 50) return Failure.INVALID;
        try {
            terms = normalizer.terms(query);
            continuation = cursors.decode(cursor);
        } catch (IllegalArgumentException invalid) {
            return Failure.INVALID;
        }
        try {
            if (expired(deadlineNanos)) return Failure.UNAVAILABLE;
            var observed = source.read(deadlineNanos);
            if (observed.isEmpty() || expired(deadlineNanos)) return Failure.UNAVAILABLE;
            var matches = new java.util.ArrayList<Match>();
            for (var item : observed.get()) {
                if (expired(deadlineNanos)) return Failure.UNAVAILABLE;
                String name = normalizer.normalize(item.name());
                String description = normalizer.normalize(item.description());
                if (terms.stream().allMatch(term -> name.contains(term) || description.contains(term))) {
                    matches.add(new Match(item.productId(), item.name()));
                }
            }
            matches.sort(ORDER);
            byte[] marker = cursors.marker(terms, pageSize, matches);
            int start = 0;
            if (continuation != null) {
                if (!MessageDigest.isEqual(marker, continuation.marker())) return Failure.RESTART;
                while (start < matches.size() && !matches.get(start).productId().equals(continuation.anchor())) start++;
                if (start == matches.size()) return Failure.RESTART;
                start++;
            }
            int end = Math.min(start + pageSize, matches.size());
            String next = end < matches.size() ? cursors.encode(matches.get(end - 1).productId(), marker) : null;
            return expired(deadlineNanos) ? Failure.UNAVAILABLE : new Page(List.copyOf(matches.subList(start, end)),
                    pageSize, next, "PRODUCT", "COMPLETE", "REVALIDATED_FOR_RESPONSE");
        } catch (SearchableProductSource.CleanupUnconfirmed uncertain) {
            throw uncertain;
        } catch (RuntimeException unexpected) {
            return Failure.ERROR;
        }
    }

    private boolean expired(long deadlineNanos) {
        return deadlineNanos - System.nanoTime() <= 0 || Thread.currentThread().isInterrupted();
    }
}
