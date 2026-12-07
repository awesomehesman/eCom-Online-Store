package com.enterprise.fashion.ecommerce.product.domain.model;

import java.util.regex.Pattern;

/** Stable opaque public reference; construction proves no existence, membership or authority. */
public record ProductId(String value) {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_-]{1,128}");

    public ProductId {
        if (value == null || !IDENTIFIER.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid Product identifier");
        }
    }
}
