package com.enterprise.fashion.ecommerce.search.adapter.out.product;

import java.util.List;
import java.util.Optional;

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
            return observed.map(items -> items.stream()
                    .map(item -> new ProductDescription(item.productId(), item.name(), item.description(),
                            item.variants().stream().map(variant -> new VariantAttributes(variant.family(),
                                    variant.size(), variant.colour(), variant.sizeApplicable(),
                                    variant.colourApplicable())).toList())).toList());
        } catch (ReadSearchableProducts.CleanupUnconfirmed uncertain) {
            throw new CleanupUnconfirmed();
        }
    }
}
