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
        var search = new SearchStorefrontProducts((deadline, includeVariants) -> { throw new AssertionError("Unexpected source read"); });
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
        assertThat(new SearchStorefrontProducts((ignored, includeVariants) -> Optional.empty())
                .search("café linen", 1, page.nextCursor(), deadline())).isEqualTo(UNAVAILABLE);
    }

    @Test
    void acceptsEveryCanonicalTypedSizeAndRejectsAliasesAndMisplacedNamespaces() {
        var search = search();
        var sizes = new java.util.ArrayList<String>();
        for (String code : List.of("XS", "S", "M", "L", "XL", "XXL", "XXXL")) sizes.add("Apparel:" + code);
        for (int half = 6; half <= 26; half++) {
            sizes.add("Footwear:UK:" + (half / 2) + (half % 2 == 0 ? "" : ".5"));
        }
        sizes.add("Accessories:ONE_SIZE");
        assertThat(sizes).hasSize(29);
        for (String size : sizes) {
            assertThat(search.search(null, size, "BLACK", null, 20, null, deadline()))
                    .isInstanceOfSatisfying(SearchStorefrontProducts.Page.class,
                            page -> assertThat(page.items()).isEmpty());
        }
        for (String invalid : List.of("", "Apparel:7", "Apparel:m", "Footwear:EU:7", "Footwear:UK:7.0",
                "Footwear:UK:13.5", "Accessories:M", "Apparel:M\n")) {
            assertThat(search.search(null, invalid, null, null, 20, null, deadline())).isEqualTo(INVALID);
        }
        assertThat(search.search(null, null, "black", null, 20, null, deadline())).isEqualTo(INVALID);
        assertThat(search.search(" ", null, "BLACK", null, 20, null, deadline())).isEqualTo(INVALID);
        assertThat(search.search(null, null, null, "name-asc", 20, null, deadline())).isEqualTo(INVALID);
    }

    @Test
    void requiresBothAttributesOnOneVariantAndUsesNormalizedNameWithIdTieBreak() {
        var medium = new SearchableProductSource.VariantAttributes("Apparel", "M", "BLACK", true, true);
        var noColour = new SearchableProductSource.VariantAttributes("Apparel", "M", null, true, false);
        var large = new SearchableProductSource.VariantAttributes("Apparel", "L", "BLACK", true, true);
        var split = new SearchableProductSource.ProductDescription("split", "A", "linen", List.of(noColour, large));
        var first = new SearchableProductSource.ProductDescription("B", "  CAFe\u0301 ", "linen", List.of(medium));
        var second = new SearchableProductSource.ProductDescription("b", "café", "linen", List.of(medium));
        var earlierName = new SearchableProductSource.ProductDescription("z", "a", "linen", List.of(medium));
        var search = search(split, first, second, earlierName);
        var page = (SearchStorefrontProducts.Page) search.search("linen", "Apparel:M", "BLACK",
                "name-asc", 2, null, deadline());
        assertThat(page.items()).extracting(SearchStorefrontProducts.Match::productId).containsExactly("z", "B");
        assertThat(new SearchCursorCodec().decode(page.nextCursor()).version()).isEqualTo(2);
        var next = (SearchStorefrontProducts.Page) search.search("LINEN", "Apparel:M", "BLACK",
                "name-asc", 2, page.nextCursor(), deadline());
        assertThat(next.items()).extracting(SearchStorefrontProducts.Match::productId).containsExactly("b");
        assertThat(next.nextCursor()).isNull();
        assertThat(search.search("linen", "Apparel:M", null, "name-asc", 2, page.nextCursor(), deadline()))
                .isEqualTo(RESTART);
        assertThat(search.search("linen", "Apparel:M", "BLACK", null, 2, page.nextCursor(), deadline()))
                .isEqualTo(RESTART);
        assertThat(search(second, earlierName).search("linen", "Apparel:M", "BLACK",
                "name-asc", 2, page.nextCursor(), deadline())).isEqualTo(RESTART);
    }

    private SearchStorefrontProducts search(SearchableProductSource.ProductDescription... items) {
        return new SearchStorefrontProducts((ignored, includeVariants) -> Optional.of(List.of(items)));
    }

    private long deadline() { return System.nanoTime() + TimeUnit.SECONDS.toNanos(5); }
}
