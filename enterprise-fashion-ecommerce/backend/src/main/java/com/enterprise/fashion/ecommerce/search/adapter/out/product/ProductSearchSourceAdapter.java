package com.enterprise.fashion.ecommerce.search.adapter.out.product;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.product.application.usecase.ReadSearchableProducts;
import com.enterprise.fashion.ecommerce.search.application.SearchableProductSource;

public final class ProductSearchSourceAdapter implements SearchableProductSource {
    private final ReadSearchableProducts products;

    public ProductSearchSourceAdapter(ReadSearchableProducts products) {
        this.products = products;
    }

    @Override
    public Optional<List<ProductDescription>> read(long deadlineNanos, boolean includeVariants) {
        try {
            var observed = includeVariants ? products.read(deadlineNanos, true) : products.read(deadlineNanos);
            return observed.map(ProductSearchSourceAdapter::descriptions);
        } catch (ReadSearchableProducts.CleanupUnconfirmed uncertain) {
            throw new CleanupUnconfirmed();
        }
    }

    @Override
    public Optional<PriceObservation> observePrice(UUID request, long deadlineNanos) {
        if (!(products instanceof ReadSearchableProducts.PriceCoverage coverage)) return Optional.empty();
        try {
            return coverage.observePriceSearch(request, deadlineNanos).map(observation ->
                    new PriceObservation(descriptions(observation.products()), () -> {
                        try {
                            return coverage.verifyPriceSearch(observation, request, deadlineNanos);
                        } catch (ReadSearchableProducts.CleanupUnconfirmed uncertain) {
                            throw new CleanupUnconfirmed();
                        }
                    }));
        } catch (ReadSearchableProducts.CleanupUnconfirmed uncertain) {
            throw new CleanupUnconfirmed();
        }
    }

    private static List<ProductDescription> descriptions(List<ReadSearchableProducts.ProductDescription> items) {
        return items.stream().map(item -> new ProductDescription(item.productId(), item.name(), item.description(),
                item.variants().stream().map(variant -> new VariantAttributes(variant.variantId(), variant.family(),
                        variant.size(), variant.colour(), variant.sizeApplicable(), variant.colourApplicable()))
                        .toList())).toList();
    }
}
