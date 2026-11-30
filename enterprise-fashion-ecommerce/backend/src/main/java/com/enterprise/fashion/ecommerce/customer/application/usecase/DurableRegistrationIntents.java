package com.enterprise.fashion.ecommerce.customer.application.usecase;

import java.util.Objects;

import com.enterprise.fashion.ecommerce.customer.application.port.out.RegistrationIntentPersistencePort;
import com.enterprise.fashion.ecommerce.customer.application.port.out.RegistrationIntentPersistencePort.Outcome;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent.IdempotencyKey;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent.ProtectedScope;

/** Closed REG-01 composition. Accepts trusted scope references without issuing or verifying them. */
public final class DurableRegistrationIntents {
    private final RegistrationIntentPersistencePort persistence;

    public DurableRegistrationIntents(RegistrationIntentPersistencePort persistence) {
        this.persistence = Objects.requireNonNull(persistence);
    }

    public Outcome accept(ProtectedScope scope, IdempotencyKey key) {
        return scope == null || key == null ? Outcome.Status.DENIED : persistence.accept(scope, key);
    }

    /** Reconciliation is observation only and cannot create an intent. */
    public Outcome observe(ProtectedScope scope, IdempotencyKey key) {
        return scope == null || key == null ? Outcome.Status.DENIED : persistence.observe(scope, key);
    }

    public Outcome recordExpiry(ProtectedScope scope, IdempotencyKey key) {
        return scope == null || key == null ? Outcome.Status.DENIED : persistence.recordExpiry(scope, key);
    }
}
