package com.enterprise.fashion.ecommerce.inventory.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Intent;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPersistencePort.Operation;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPersistencePort.Stored;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;

public interface ReservationRecoveryStore {
    Optional<Stock> lockStock(Resource resource);
    Optional<Operation> operation(UUID operation);
    Optional<Stored> reservation(UUID identity);
    boolean observeTime(Resource resource, Instant time);

    boolean appendRecoveredRelease(Intent intent, ReservationRecoveryAuthority.Grant grant, Instant time,
            Instant expiry, UUID creationOperation);
}
