package com.enterprise.fashion.ecommerce.search.application;

import java.util.List;
import java.util.Optional;

public interface SearchableProductSource {
    record ProductDescription(String productId, String name, String description) {
        @Override public String toString() { return "ProductDescription[public projection]"; }
    }

    final class CleanupUnconfirmed extends RuntimeException {
        public CleanupUnconfirmed() { super("Search source cleanup unconfirmed"); }
    }

    Optional<List<ProductDescription>> read(long deadlineNanos);
}
