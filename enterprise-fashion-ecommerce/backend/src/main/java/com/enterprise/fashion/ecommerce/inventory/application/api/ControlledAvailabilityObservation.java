package com.enterprise.fashion.ecommerce.inventory.application.api;

/** Inventory-owned, quantity-free observation with location bound by the Inventory composition. */
@FunctionalInterface
public interface ControlledAvailabilityObservation {
    State observe(String productId, String variantId);

    enum State { POSITIVE, ZERO, NOT_ESTABLISHED, UNAVAILABLE }
}
