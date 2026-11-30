package com.enterprise.fashion.ecommerce.customer.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Customer-local acceptance of an intent, with no registration completion or access authority. */
public record RegistrationIntent(Id id, Instant acceptedAt, Instant bindingExpiresAt) {
    public static final Duration BINDING_DURATION = Duration.ofDays(7);

    public RegistrationIntent {
        Objects.requireNonNull(id, "Intent ID is required");
        Objects.requireNonNull(acceptedAt, "Acceptance time is required");
        if (!acceptedAt.plus(BINDING_DURATION).equals(bindingExpiresAt)) {
            throw new IllegalArgumentException("Invalid binding deadline");
        }
    }

    public boolean eligibleAt(Instant now) {
        return !now.isBefore(acceptedAt) && now.isBefore(bindingExpiresAt);
    }

    public record Id(UUID value) {
        public Id {
            Objects.requireNonNull(value, "Intent ID value is required");
        }

        @Override
        public String toString() {
            return "RegistrationIntent.Id[redacted]";
        }
    }

    /** A previously established opaque scope reference. This type grants no live continuation. */
    public record ProtectedScope(UUID value) {
        public ProtectedScope {
            Objects.requireNonNull(value, "Protected scope is required");
        }

        @Override
        public String toString() {
            return "RegistrationIntent.ProtectedScope[redacted]";
        }
    }

    /** Used only by the isolated registration-intent operation. */
    public record IdempotencyKey(UUID value) {
        public IdempotencyKey {
            Objects.requireNonNull(value, "Idempotency key is required");
        }

        @Override
        public String toString() {
            return "RegistrationIntent.IdempotencyKey[redacted]";
        }
    }
}
