package com.enterprise.fashion.ecommerce.search.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

public interface SearchableProductSource {
    record VariantAttributes(String variantId, String family, String size, String colour, boolean sizeApplicable,
            boolean colourApplicable) {
        public VariantAttributes(String family, String size, String colour, boolean sizeApplicable, boolean colourApplicable) {
            this(null, family, size, colour, sizeApplicable, colourApplicable);
        }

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

    record PriceObservation(List<ProductDescription> products, BooleanSupplier current) {
        public PriceObservation { products = List.copyOf(products); }
        @Override public String toString() { return "PriceObservation[redacted]"; }
    }

    default Optional<PriceObservation> observePrice(UUID request, long deadlineNanos) {
        return Optional.empty();
    }

    final class CleanupUnconfirmed extends RuntimeException {
        public CleanupUnconfirmed() { super("Search source cleanup unconfirmed"); }
    }

    default Optional<List<ProductDescription>> read(long deadlineNanos) {
        return read(deadlineNanos, false);
    }

    Optional<List<ProductDescription>> read(long deadlineNanos, boolean includeVariants);
}
