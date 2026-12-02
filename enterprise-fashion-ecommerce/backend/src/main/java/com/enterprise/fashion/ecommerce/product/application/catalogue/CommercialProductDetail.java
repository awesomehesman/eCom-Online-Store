package com.enterprise.fashion.ecommerce.product.application.catalogue;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.function.BiFunction;

import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductVariantId;

/** Product-owned composition. Isolated wiring adapts the two owner-exported observations. */
public final class CommercialProductDetail {
    public enum PriceState { CURRENT, NOT_ESTABLISHED, UNAVAILABLE }
    public enum Availability { POSITIVE, ZERO, NOT_ESTABLISHED, UNAVAILABLE }

    public record Price(PriceState state, BigDecimal amount, String currency) {
        public Price {
            Objects.requireNonNull(state);
            if (state == PriceState.CURRENT ? amount == null || amount.signum() <= 0 || !"ZAR".equals(currency) : amount != null || currency != null) {
                throw new IllegalArgumentException("Invalid commercial price representation");
            }
        }
    }

    public record Representation(String productId, String variantId, Price basePrice, Availability availability) {}

    public record Result(ProductCatalogueQueryService.DetailResult visibility, Representation representation) {}

    private final ProductCatalogueQueryService products;
    private final BiFunction<String, String, Price> prices;
    private final BiFunction<String, String, Availability> inventory;

    public CommercialProductDetail(ProductCatalogueQueryService products, BiFunction<String, String, Price> prices,
            BiFunction<String, String, Availability> inventory) {
        this.products = Objects.requireNonNull(products);
        this.prices = Objects.requireNonNull(prices);
        this.inventory = Objects.requireNonNull(inventory);
    }

    public Result observe(ProductId product, ProductVariantId variant) {
        return products.commercialDetail(product, variant, () -> new Representation(product.value(), variant.value(),
                Objects.requireNonNull(prices.apply(product.value(), variant.value())),
                Objects.requireNonNull(inventory.apply(product.value(), variant.value()))));
    }
}
