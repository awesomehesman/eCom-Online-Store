package com.enterprise.fashion.ecommerce.inventory.application.port.out;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment.Binding;

public interface InventoryCommitmentStore extends ReservationRecoveryStore {
    record Committed(Binding binding, Instant recordedAt, UUID releaseOperation) {}

    Optional<Committed> commitment(UUID conversionOperation);
    boolean appendCommitment(Binding binding, Instant time, UUID actor, String authorization);
    boolean appendCommitmentRelease(UUID operation, UUID conversionOperation, Instant time, UUID actor, String authorization);
}
