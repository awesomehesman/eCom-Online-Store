package com.enterprise.fashion.ecommerce.pricing.application.api;

import java.math.BigDecimal;

/** Pricing-owned observation of an exact subject in the isolated commercial composition. */
@FunctionalInterface
public interface ControlledBasePriceObservation {
    Result observe(String productId, String variantId);

    enum State { CURRENT, MISSING, WITHDRAWN, HISTORICAL, UNPROVEN, INCONSISTENT, UNAVAILABLE }

    record Result(State state, BigDecimal amount, String currency) {}
}
