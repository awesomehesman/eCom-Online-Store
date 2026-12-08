package com.enterprise.fashion.ecommerce.category.domain.model;

import java.util.Objects;
import java.util.UUID;

/**
 * Stable opaque Category identity. RFC 4122 UUID version 4 with variant 2 (Leach-Salz).
 * Canonical text is lowercase hyphenated; non-canonical forms are rejected.
 */
public record CategoryId(UUID value) {

    public CategoryId {
        Objects.requireNonNull(value, "Category identifier required");
        if (value.version() != 4 || value.variant() != 2) {
            throw new IllegalArgumentException("Invalid Category identifier");
        }
    }

    /**
     * Parses canonical lowercase hyphenated UUID text.
     * Rejects nil, wrong version/variant, and non-canonical representations.
     */
    public static CategoryId parse(String text) {
        if (text == null || text.length() != 36) {
            throw new IllegalArgumentException("Invalid Category identifier");
        }
        UUID parsed;
        try {
            parsed = UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid Category identifier");
        }
        if (!parsed.toString().equals(text)) {
            throw new IllegalArgumentException("Invalid Category identifier");
        }
        return new CategoryId(parsed);
    }

    /**
     * Stable public reference independent of mutable labels.
     * Uses the same canonical UUID representation.
     */
    public String publicReference() {
        return value.toString();
    }
}
