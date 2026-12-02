package com.enterprise.fashion.ecommerce.inventory.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;

public record StockReservation(UUID identity, Resource resource, String checkout, long quantity,
        Instant createdAt, Instant expiresAt) {
    public StockReservation {
        Objects.requireNonNull(identity);
        Objects.requireNonNull(resource);
        Objects.requireNonNull(createdAt);
        Objects.requireNonNull(expiresAt);
        if (!safeReference(checkout) || quantity <= 0 || !expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("Invalid Stock Reservation");
        }
    }

    public enum State { ACTIVE, EXPIRED, RELEASED }

    public State stateAt(Instant time, boolean released) {
        if (time.isBefore(createdAt)) throw new IllegalArgumentException("Time precedes reservation creation");
        if (released) return State.RELEASED;
        return time.isBefore(expiresAt) ? State.ACTIVE : State.EXPIRED;
    }

    public static Instant deadline(Instant creation, Duration hold) {
        if (hold == null || hold.isNegative() || hold.isZero() || hold.getNano() % 1000 != 0) {
            throw new IllegalArgumentException("Positive microsecond-aligned controlled duration required");
        }
        // Limit the persisted timestamp to a range supported by both Java and PostgreSQL.
        var expires = creation.plus(hold);
        if (expires.isAfter(Instant.parse("9999-12-31T23:59:59.999999Z"))) {
            throw new IllegalArgumentException("Reservation deadline outside supported storage range");
        }
        return expires;
    }

    public static long available(long stock, Iterable<Long> active) {
        if (stock < 0) throw new IllegalArgumentException("Invalid Stock");
        long remaining = stock;
        for (long quantity : active) {
            if (quantity <= 0 || quantity > remaining) throw new IllegalArgumentException("Inconsistent allocation");
            remaining -= quantity;
        }
        return remaining;
    }

    public static boolean safeReference(String value) {
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
    }
}
