package com.enterprise.fashion.ecommerce.search.application;

import java.util.List;
import java.util.Optional;

public interface SearchableProductSource {
    record VariantAttributes(String family, String size, String colour, boolean sizeApplicable,
            boolean colourApplicable) {
        @Override public String toString() { return "VariantAttributes[redacted]"; }
    }

    record ProductDescription(String productId, String name, String description, List<VariantAttributes> variants) {
        public ProductDescription {
            variants = List.copyOf(variants);
        }

        public ProductDescription(String productId, String name, String description) {
            this(productId, name, description, List.of());
        }

        @Override public String toString() { return "ProductDescription[public projection]"; }
    }

    final class CleanupUnconfirmed extends RuntimeException {
        public CleanupUnconfirmed() { super("Search source cleanup unconfirmed"); }
    }

    default Optional<List<ProductDescription>> read(long deadlineNanos) {
        return read(deadlineNanos, false);
    }

    Optional<List<ProductDescription>> read(long deadlineNanos, boolean includeVariants);
}
