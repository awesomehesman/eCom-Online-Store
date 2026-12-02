package com.enterprise.fashion.ecommerce.inventory.application.port.out;

import java.time.Duration;

import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;

/** Only an explicitly composed policy may establish the bounded obligation model. */
@FunctionalInterface
public interface ReservationPolicyPort {
    enum Scope {
        FIXED_STOCK_RESERVATIONS_ONLY, COMMITMENTS_NOT_EXCLUDED, SAFETY_STOCK_UNRESOLVED,
        FIXED_STOCK_NOT_ESTABLISHED, UNKNOWN
    }

    record Policy(String reference, String location, Scope scope, Duration duration) {}

    Policy current(Resource resource);
}
