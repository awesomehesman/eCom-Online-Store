package com.enterprise.fashion.ecommerce.inventory.domain.model;

import java.util.Objects;

public record Stock(Resource resource, long quantity) {
    public Stock {
        Objects.requireNonNull(resource);
        if (quantity < 0) throw new IllegalArgumentException("Stock quantity cannot be negative");
    }

    public record Resource(InventoryResourceReference association, String location) {
        public Resource {
            Objects.requireNonNull(association);
            if (location == null || !location.matches("[A-Za-z0-9_-]{1,128}")) {
                throw new IllegalArgumentException("Explicit logical Stock Location required");
            }
        }
    }
}
