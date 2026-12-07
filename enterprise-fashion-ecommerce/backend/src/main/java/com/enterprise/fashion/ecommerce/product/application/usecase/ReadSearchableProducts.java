package com.enterprise.fashion.ecommerce.product.application.usecase;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Product-owned read contract. Only currently authorized descriptions cross this boundary. */
public interface ReadSearchableProducts {
    record VariantAttributes(String variantId, String family, String size, String colour, boolean sizeApplicable,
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

    interface PriceCoverage extends ReadSearchableProducts {
        Optional<ProductPublicationOperations.PriceSearchObservation> observePriceSearch(UUID request, long deadlineNanos);
        boolean verifyPriceSearch(ProductPublicationOperations.PriceSearchObservation observation, UUID request,
                long deadlineNanos);
    }

    /** The caller cannot assume the database operation has terminated. */
    final class CleanupUnconfirmed extends RuntimeException {
        public CleanupUnconfirmed() { super("Product read cleanup unconfirmed"); }
    }

    /** Empty Optional signifies unproven coverage, not a verified empty source. */
    default Optional<List<ProductDescription>> read(long deadlineNanos) {
        return read(deadlineNanos, false);
    }

    Optional<List<ProductDescription>> read(long deadlineNanos, boolean includeVariants);
}
