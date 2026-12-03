package com.enterprise.fashion.ecommerce.inventory.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Grant;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.Intent;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import com.enterprise.fashion.ecommerce.inventory.domain.model.StockReservation;

/** The owning READ COMMITTED transaction locks the exact V22 resource before allocation reads. */
public interface ReservationPersistencePort {
    record Stored(StockReservation reservation, UUID creationOperation, boolean released, boolean converted) {
        public Stored(StockReservation reservation, UUID creationOperation, boolean released) {
            this(reservation, creationOperation, released, false);
        }
    }
    record Operation(Intent intent, Instant expiresAt) {}

    Optional<Stock> lockStock(Resource resource);
    boolean observeTime(Resource resource, Instant time);
    Optional<Operation> operation(UUID operation);
    Optional<Stored> reservation(UUID identity);
    List<Long> activeQuantities(Resource resource, Instant time);
    boolean append(Grant grant, Instant time, Instant expiresAt, UUID creationOperation);
}
