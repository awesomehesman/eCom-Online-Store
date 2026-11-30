package com.enterprise.fashion.ecommerce.customer.application.port.out;

import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent.IdempotencyKey;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent.ProtectedScope;

/** Independent Customer-local commits and observations for the isolated intent operation. */
public interface RegistrationIntentPersistencePort {
    Outcome accept(ProtectedScope scope, IdempotencyKey key);

    Outcome observe(ProtectedScope scope, IdempotencyKey key);

    /** Explicitly records expiry for an existing due binding. Creates no intent. */
    Outcome recordExpiry(ProtectedScope scope, IdempotencyKey key);

    sealed interface Outcome {
        record Accepted(RegistrationIntent intent) implements Outcome {}
        record Existing(RegistrationIntent intent) implements Outcome {}
        enum Status implements Outcome { DENIED, ABSENT, INELIGIBLE, EXPIRED, EXPIRY_REQUIRED, NOT_DUE, UNAVAILABLE, UNCERTAIN }
    }
}
