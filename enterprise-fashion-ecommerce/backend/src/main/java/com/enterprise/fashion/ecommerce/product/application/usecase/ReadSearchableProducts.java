package com.enterprise.fashion.ecommerce.product.application.usecase;

import java.util.List;
import java.util.Optional;

/** Product-owned read contract. Only currently authorized descriptions cross this boundary. */
public interface ReadSearchableProducts {
    record ProductDescription(String productId, String name, String description) {
        @Override public String toString() { return "ProductDescription[public projection]"; }
    }

    /** The caller cannot assume the database operation has terminated. */
    final class CleanupUnconfirmed extends RuntimeException {
        public CleanupUnconfirmed() { super("Product read cleanup unconfirmed"); }
    }

    /** Empty Optional signifies unproven coverage, not a verified empty source. */
    Optional<List<ProductDescription>> read(long deadlineNanos);
}
