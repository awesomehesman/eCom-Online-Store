package com.enterprise.fashion.ecommerce.order.application.port.out;

import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.order.domain.model.Order;

/**
 * Order persistence port following hexagonal architecture. Persistence adapters
 * own their transactions and never expose owning persistence to orchestration.
 */
public interface OrderPersistencePort {

    /**
     * Creates a new Order with its lines atomically.
     * Returns false if an Order with this checkout already exists.
     */
    boolean create(Order order);

    /**
     * Finds an Order by its unique identifier.
     */
    Optional<Order> findById(UUID orderId);

    /**
     * Finds an Order by checkout reference.
     */
    Optional<Order> findByCheckout(UUID checkoutId);

    /**
     * Finds all Orders for an owner, ordered by creation time descending.
     */
    java.util.List<Order> findByOwner(UUID ownerId);

    /**
     * Updates an Order's status and optional fields. Returns false if revision conflict.
     */
    boolean update(Order order);

    /**
     * Records a committed operation for idempotency. Returns false if already recorded.
     */
    boolean recordOperation(UUID orderId, UUID operationId, String operationType, Object evidence);

    /**
     * Checks if an operation was already committed.
     */
    Optional<CommittedOperation> findOperation(UUID operationId);

    record CommittedOperation(UUID orderId, UUID operationId, String operationType, Object evidence) {}
}
