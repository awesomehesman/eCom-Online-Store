package com.enterprise.fashion.ecommerce.pricing.application.port.out;

import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Authorized;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Intent;

/** Exact committed Pricing mutation evidence, accessed inside the owning transaction. */
public interface BasePriceOperationAuditPort {
    void append(Authorized authorization);
    Optional<Intent> find(UUID operation);
    boolean isCurrentAssignment(Intent intent);
}
