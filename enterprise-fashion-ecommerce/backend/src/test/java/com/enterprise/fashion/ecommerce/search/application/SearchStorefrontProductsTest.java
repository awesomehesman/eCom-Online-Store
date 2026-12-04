package com.enterprise.fashion.ecommerce.search.application;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static com.enterprise.fashion.ecommerce.search.application.SearchStorefrontProducts.Failure.INVALID;
import static com.enterprise.fashion.ecommerce.search.application.SearchStorefrontProducts.Failure.RESTART;
import static com.enterprise.fashion.ecommerce.search.application.SearchStorefrontProducts.Failure.UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;

class SearchStorefrontProductsTest {
    private static final SearchableProductSource.ProductDescription FIRST =
            new SearchableProductSource.ProductDescription("Z", "Café", "100% linen");
    private static final SearchableProductSource.ProductDescription SECOND =
            new SearchableProductSource.ProductDescription("a", "Café shirt", "100% LINEN");

    @Test
    void matchesLiteralNfcTermsAcrossPublicFieldsInByteOrder() {
        var search = search(SECOND, FIRST);
        var page = (SearchStorefrontProducts.Page) search.search("  CAFE\u0301\u0085linen 100% linen", 20, null, deadline());
        assertThat(page.items()).extracting(SearchStorefrontProducts.Match::productId).containsExactly("Z", "a");
        assertThat(((SearchStorefrontProducts.Page) search.search("cafe", 20, null, deadline())).items()).isEmpty();
        assertThat(((SearchStorefrontProducts.Page) search.search("Ｃafé", 20, null, deadline())).items()).isEmpty();
    }

    @Test
    void rejectsMalformedUnicodeCountsAndBoundsBeforeReadingSource() {
        var search = new SearchStorefrontProducts(deadline -> { throw new AssertionError("Unexpected source read"); });
        for (String value : List.of(" ", "a", "a\ud800", "ab\u200b", "a\u0000b", "a b c d e f g h i", "x".repeat(81),
                "界".repeat(107))) {
            assertThat(search.search(value, 20, null, deadline())).isEqualTo(INVALID);
        }
        assertThat(search.search("café", 51, null, deadline())).isEqualTo(INVALID);
        assertThat(search.search("café", 1, "AB=", deadline())).isEqualTo(INVALID);
    }

    @Test
    void recomputesContextAndRejectsIncompatibleOrForgedContinuation() {
        var search = search(SECOND, FIRST);
        var page = (SearchStorefrontProducts.Page) search.search("café linen", 1, null, deadline());
        assertThat(page.items()).extracting(SearchStorefrontProducts.Match::productId).containsExactly("Z");
        var next = (SearchStorefrontProducts.Page) search.search("LINEN café", 1, page.nextCursor(), deadline());
        assertThat(next.items()).extracting(SearchStorefrontProducts.Match::productId).containsExactly("a");
        assertThat(next.nextCursor()).isNull();
        assertThat(search.search("café", 1, page.nextCursor(), deadline())).isEqualTo(RESTART);
        assertThat(search.search("café linen", 2, page.nextCursor(), deadline())).isEqualTo(RESTART);
        assertThat(search(SECOND).search("café linen", 1, page.nextCursor(), deadline())).isEqualTo(RESTART);
        var codec = new SearchCursorCodec();
        var forged = codec.encode("hidden", codec.decode(page.nextCursor()).marker());
        assertThat(search.search("café linen", 1, forged, deadline())).isEqualTo(RESTART);
        assertThat(new SearchStorefrontProducts(ignored -> Optional.empty())
                .search("café linen", 1, page.nextCursor(), deadline())).isEqualTo(UNAVAILABLE);
    }

    private SearchStorefrontProducts search(SearchableProductSource.ProductDescription... items) {
        return new SearchStorefrontProducts(ignored -> Optional.of(List.of(items)));
    }

    private long deadline() { return System.nanoTime() + TimeUnit.SECONDS.toNanos(5); }
}
