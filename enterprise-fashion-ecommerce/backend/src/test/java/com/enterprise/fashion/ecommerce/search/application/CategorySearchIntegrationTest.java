package com.enterprise.fashion.ecommerce.search.application;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.enterprise.fashion.ecommerce.category.application.api.SearchCategoryEvidence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for Category-aware Search functionality.
 * <p>
 * These tests verify the SearchStorefrontProducts.search() method with categoryId
 * parameter, using mock Category and Product sources.
 */
class CategorySearchIntegrationTest {
    private static final String CATEGORY_A = "00000000-0000-4000-a000-000000000001";
    private static final String PRODUCT_1 = "product-alpha";
    private static final String PRODUCT_2 = "product-bravo";
    private static final String PRODUCT_3 = "product-charlie";

    private SearchableProductSource productSource;
    private SearchCategoryEvidence categoryEvidence;
    private SearchStorefrontProducts search;

    @BeforeEach
    void setUp() {
        productSource = mock(SearchableProductSource.class);
        categoryEvidence = mock(SearchCategoryEvidence.class);
        search = new SearchStorefrontProducts(productSource, null, categoryEvidence,
                (phase, elapsed) -> { });
    }

    @Test
    void categorySearchReturnsOnlyMembersOfEnabledCategory() {
        // Given: Products where only 1 and 2 are members of Category A
        UUID categoryId = UUID.fromString(CATEGORY_A);
        var products = List.of(
                new SearchableProductSource.ProductDescription(PRODUCT_1, "Alpha Coat", "Warm coat",
                        List.of(variant("v1", "Apparel", "M", "BLACK"))),
                new SearchableProductSource.ProductDescription(PRODUCT_2, "Bravo Jacket", "Light jacket",
                        List.of(variant("v2", "Apparel", "L", "BLACK"))),
                new SearchableProductSource.ProductDescription(PRODUCT_3, "Charlie Vest", "Vest item",
                        List.of(variant("v3", "Apparel", "S", "BLACK")))
        );

        when(productSource.observePrice(any(UUID.class), anyLong()))
                .thenReturn(java.util.Optional.of(
                        new SearchableProductSource.PriceObservation(products, () -> true)));

        // Category A is ENABLED with revision 1; Products 1 and 2 are members
        var categoryBatch = new SearchCategoryEvidence.Batch(
                new SearchCategoryEvidence.NavigationEvidence(categoryId,
                        SearchCategoryEvidence.NavigationState.ENABLED, 1),
                List.of(
                        new SearchCategoryEvidence.MembershipEvidence(PRODUCT_1, categoryId, 1),
                        new SearchCategoryEvidence.MembershipEvidence(PRODUCT_2, categoryId, 2),
                        new SearchCategoryEvidence.MembershipEvidence(PRODUCT_3, null, 0) // Not a member
                )
        );
        when(categoryEvidence.observe(eq(categoryId), anyList(), anyLong()))
                .thenReturn(categoryBatch);

        // When: Search with category filter
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        var result = search.search(null, null, null, null, null, null, null,
                CATEGORY_A, 20, null, deadline);

        // Then: Only members are returned
        assertThat(result).isInstanceOf(SearchStorefrontProducts.Page.class);
        var page = (SearchStorefrontProducts.Page) result;
        assertThat(page.items()).extracting(SearchStorefrontProducts.Match::productId)
                .containsExactly(PRODUCT_1, PRODUCT_2);
    }

    @Test
    void categorySearchWithKeywordFiltersBothCriteria() {
        UUID categoryId = UUID.fromString(CATEGORY_A);
        var products = List.of(
                new SearchableProductSource.ProductDescription(PRODUCT_1, "Alpha Coat", "Warm winter coat",
                        List.of(variant("v1", "Apparel", "M", "BLACK"))),
                new SearchableProductSource.ProductDescription(PRODUCT_2, "Bravo Jacket", "Light summer jacket",
                        List.of(variant("v2", "Apparel", "L", "BLACK")))
        );

        when(productSource.observePrice(any(UUID.class), anyLong()))
                .thenReturn(java.util.Optional.of(
                        new SearchableProductSource.PriceObservation(products, () -> true)));

        var categoryBatch = new SearchCategoryEvidence.Batch(
                new SearchCategoryEvidence.NavigationEvidence(categoryId,
                        SearchCategoryEvidence.NavigationState.ENABLED, 1),
                List.of(
                        new SearchCategoryEvidence.MembershipEvidence(PRODUCT_1, categoryId, 1),
                        new SearchCategoryEvidence.MembershipEvidence(PRODUCT_2, categoryId, 2)
                )
        );
        when(categoryEvidence.observe(eq(categoryId), anyList(), anyLong()))
                .thenReturn(categoryBatch);

        // When: Search for "winter" in Category A
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        var result = search.search("winter", null, null, null, null, null, null,
                CATEGORY_A, 20, null, deadline);

        // Then: Only Product 1 matches both keyword and category
        assertThat(result).isInstanceOf(SearchStorefrontProducts.Page.class);
        var page = (SearchStorefrontProducts.Page) result;
        assertThat(page.items()).extracting(SearchStorefrontProducts.Match::productId)
                .containsExactly(PRODUCT_1);
    }

    @Test
    void nonEnabledCategoryReturnsInvalid() {
        UUID categoryId = UUID.fromString(CATEGORY_A);
        var products = List.of(
                new SearchableProductSource.ProductDescription(PRODUCT_1, "Alpha Coat", "Warm coat",
                        List.of(variant("v1", "Apparel", "M", "BLACK")))
        );

        when(productSource.observePrice(any(UUID.class), anyLong()))
                .thenReturn(java.util.Optional.of(
                        new SearchableProductSource.PriceObservation(products, () -> true)));

        // Category is NOT_ENABLED
        var categoryBatch = new SearchCategoryEvidence.Batch(
                new SearchCategoryEvidence.NavigationEvidence(categoryId,
                        SearchCategoryEvidence.NavigationState.NOT_ENABLED, 0),
                List.of(new SearchCategoryEvidence.MembershipEvidence(PRODUCT_1, null, 0))
        );
        when(categoryEvidence.observe(eq(categoryId), anyList(), anyLong()))
                .thenReturn(categoryBatch);

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        var result = search.search(null, null, null, null, null, null, null,
                CATEGORY_A, 20, null, deadline);

        assertThat(result).isEqualTo(SearchStorefrontProducts.Failure.INVALID);
    }

    @Test
    void notFoundCategoryReturnsInvalid() {
        UUID categoryId = UUID.fromString(CATEGORY_A);
        var products = List.of(
                new SearchableProductSource.ProductDescription(PRODUCT_1, "Alpha Coat", "Warm coat",
                        List.of(variant("v1", "Apparel", "M", "BLACK")))
        );

        when(productSource.observePrice(any(UUID.class), anyLong()))
                .thenReturn(java.util.Optional.of(
                        new SearchableProductSource.PriceObservation(products, () -> true)));

        // Category NOT_FOUND
        var categoryBatch = new SearchCategoryEvidence.Batch(
                new SearchCategoryEvidence.NavigationEvidence(categoryId,
                        SearchCategoryEvidence.NavigationState.NOT_FOUND, 0),
                List.of(new SearchCategoryEvidence.MembershipEvidence(PRODUCT_1, null, 0))
        );
        when(categoryEvidence.observe(eq(categoryId), anyList(), anyLong()))
                .thenReturn(categoryBatch);

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        var result = search.search(null, null, null, null, null, null, null,
                CATEGORY_A, 20, null, deadline);

        assertThat(result).isEqualTo(SearchStorefrontProducts.Failure.INVALID);
    }

    @Test
    void withdrawnCategoryReturnsInvalid() {
        UUID categoryId = UUID.fromString(CATEGORY_A);
        var products = List.of(
                new SearchableProductSource.ProductDescription(PRODUCT_1, "Alpha Coat", "Warm coat",
                        List.of(variant("v1", "Apparel", "M", "BLACK")))
        );

        when(productSource.observePrice(any(UUID.class), anyLong()))
                .thenReturn(java.util.Optional.of(
                        new SearchableProductSource.PriceObservation(products, () -> true)));

        // Category is WITHDRAWN
        var categoryBatch = new SearchCategoryEvidence.Batch(
                new SearchCategoryEvidence.NavigationEvidence(categoryId,
                        SearchCategoryEvidence.NavigationState.WITHDRAWN, 2),
                List.of(new SearchCategoryEvidence.MembershipEvidence(PRODUCT_1, categoryId, 1))
        );
        when(categoryEvidence.observe(eq(categoryId), anyList(), anyLong()))
                .thenReturn(categoryBatch);

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        var result = search.search(null, null, null, null, null, null, null,
                CATEGORY_A, 20, null, deadline);

        assertThat(result).isEqualTo(SearchStorefrontProducts.Failure.INVALID);
    }

    @Test
    void categoryEvidenceChangeReturnsUnavailable() {
        UUID categoryId = UUID.fromString(CATEGORY_A);
        var products = List.of(
                new SearchableProductSource.ProductDescription(PRODUCT_1, "Alpha Coat", "Warm coat",
                        List.of(variant("v1", "Apparel", "M", "BLACK")))
        );

        when(productSource.observePrice(any(UUID.class), anyLong()))
                .thenReturn(java.util.Optional.of(
                        new SearchableProductSource.PriceObservation(products, () -> true)));

        // First observation
        var batchBefore = new SearchCategoryEvidence.Batch(
                new SearchCategoryEvidence.NavigationEvidence(categoryId,
                        SearchCategoryEvidence.NavigationState.ENABLED, 1),
                List.of(new SearchCategoryEvidence.MembershipEvidence(PRODUCT_1, categoryId, 1))
        );
        // Second observation has different revision (simulating concurrent change)
        var batchAfter = new SearchCategoryEvidence.Batch(
                new SearchCategoryEvidence.NavigationEvidence(categoryId,
                        SearchCategoryEvidence.NavigationState.ENABLED, 1),
                List.of(new SearchCategoryEvidence.MembershipEvidence(PRODUCT_1, categoryId, 2)) // Changed
        );

        when(categoryEvidence.observe(eq(categoryId), anyList(), anyLong()))
                .thenReturn(batchBefore)
                .thenReturn(batchAfter);

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        var result = search.search(null, null, null, null, null, null, null,
                CATEGORY_A, 20, null, deadline);

        assertThat(result).isEqualTo(SearchStorefrontProducts.Failure.UNAVAILABLE);
    }

    @Test
    void invalidCategoryIdFormatReturnsInvalid() {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);

        // Invalid UUID format
        var result = search.search(null, null, null, null, null, null, null,
                "not-a-uuid", 20, null, deadline);
        assertThat(result).isEqualTo(SearchStorefrontProducts.Failure.INVALID);

        // Version 1 UUID (not version 4)
        var result2 = search.search(null, null, null, null, null, null, null,
                "6ba7b810-9dad-11d1-80b4-00c04fd430c8", 20, null, deadline);
        assertThat(result2).isEqualTo(SearchStorefrontProducts.Failure.INVALID);
    }

    @Test
    void emptyResultForNoMatchingMembersReturnsEmptyPage() {
        UUID categoryId = UUID.fromString(CATEGORY_A);
        var products = List.of(
                new SearchableProductSource.ProductDescription(PRODUCT_1, "Alpha Coat", "Warm coat",
                        List.of(variant("v1", "Apparel", "M", "BLACK")))
        );

        when(productSource.observePrice(any(UUID.class), anyLong()))
                .thenReturn(java.util.Optional.of(
                        new SearchableProductSource.PriceObservation(products, () -> true)));

        // No products are members of Category A
        var categoryBatch = new SearchCategoryEvidence.Batch(
                new SearchCategoryEvidence.NavigationEvidence(categoryId,
                        SearchCategoryEvidence.NavigationState.ENABLED, 1),
                List.of(new SearchCategoryEvidence.MembershipEvidence(PRODUCT_1, null, 0))
        );
        when(categoryEvidence.observe(eq(categoryId), anyList(), anyLong()))
                .thenReturn(categoryBatch);

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        var result = search.search(null, null, null, null, null, null, null,
                CATEGORY_A, 20, null, deadline);

        assertThat(result).isInstanceOf(SearchStorefrontProducts.Page.class);
        var page = (SearchStorefrontProducts.Page) result;
        assertThat(page.items()).isEmpty();
    }

    @Test
    void version4CursorWithoutCategoryIdReturnsInvalid() {
        // Create a valid search first to get a cursor
        when(productSource.read(anyLong(), anyBoolean()))
                .thenReturn(java.util.Optional.of(List.of(
                        new SearchableProductSource.ProductDescription(PRODUCT_1, "Alpha Coat", "Warm coat")
                )));

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        var result = search.search("coat", null, null, null, null, null, null,
                null, 20, null, deadline);
        assertThat(result).isInstanceOf(SearchStorefrontProducts.Page.class);

        // Now try using a v4 cursor format without categoryId parameter
        // This simulates a forged or incompatible cursor
        var codec = new SearchCursorCodec();
        byte[] marker = codec.categoryMarker(List.of("coat"), null, null, CATEGORY_A, 1,
                "product-id-asc", 20, List.of(new SearchStorefrontProducts.Match(PRODUCT_1, "Alpha Coat")));
        String v4Cursor = codec.encode(4, PRODUCT_1, marker);

        // Using v4 cursor without categoryId should return INVALID
        var result2 = search.search("coat", null, null, null, null, null, null,
                null, 20, v4Cursor, deadline);
        assertThat(result2).isEqualTo(SearchStorefrontProducts.Failure.INVALID);
    }

    @Test
    void searchWithoutCategoryPreservesExistingBehavior() {
        when(productSource.read(anyLong(), anyBoolean()))
                .thenReturn(java.util.Optional.of(List.of(
                        new SearchableProductSource.ProductDescription(PRODUCT_1, "Alpha Coat", "Warm coat"),
                        new SearchableProductSource.ProductDescription(PRODUCT_2, "Bravo Jacket", "Light jacket")
                )));

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
        var result = search.search("coat", null, null, null, null, null, null,
                null, 20, null, deadline);

        assertThat(result).isInstanceOf(SearchStorefrontProducts.Page.class);
        var page = (SearchStorefrontProducts.Page) result;
        assertThat(page.items()).extracting(SearchStorefrontProducts.Match::productId)
                .containsExactly(PRODUCT_1);

        // Category evidence should not be called
        verifyNoInteractions(categoryEvidence);
    }

    private static SearchableProductSource.VariantAttributes variant(String id, String family, String size, String colour) {
        return new SearchableProductSource.VariantAttributes(id, family, size, colour, true, true);
    }
}
