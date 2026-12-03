package com.enterprise.fashion.ecommerce.payment.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Provider-neutral method and provider descriptor per 05-D05.
 * "Disabled descriptors must remain unavailable for execution and hidden from the operational storefront."
 */
public record ProviderDescriptor(
        String providerId,
        String displayName,
        MethodCategory methodCategory,
        AdapterType adapterType,
        boolean enabled,
        boolean operational,
        Instant createdAt
) {
    private static final String PROVIDER_ID_PATTERN = "^[a-z][a-z0-9_]{0,63}$";

    public enum MethodCategory {
        INSTANT_EFT,
        CARD,
        DIGITAL_WALLET,
        BNPL,
        QR_CODE,
        SYNTHETIC
    }

    public enum AdapterType {
        SYNTHETIC,
        EXTERNAL
    }

    public ProviderDescriptor {
        Objects.requireNonNull(providerId, "Provider ID required");
        Objects.requireNonNull(displayName, "Display name required");
        Objects.requireNonNull(methodCategory, "Method category required");
        Objects.requireNonNull(adapterType, "Adapter type required");
        Objects.requireNonNull(createdAt, "Created timestamp required");

        if (!providerId.matches(PROVIDER_ID_PATTERN)) {
            throw new IllegalArgumentException("Invalid provider ID format");
        }
        if (displayName.isBlank()) {
            throw new IllegalArgumentException("Display name cannot be blank");
        }
        // Cannot be operational unless enabled
        if (operational && !enabled) {
            throw new IllegalArgumentException("Cannot be operational while disabled");
        }
    }

    /**
     * Returns true if this provider can be used for Payment execution.
     * Both enabled and operational must be true.
     */
    public boolean isAvailable() {
        return enabled && operational;
    }

    /**
     * Returns true if this provider should be shown in the storefront.
     * Enabled providers are visible; disabled providers are hidden.
     */
    public boolean isVisible() {
        return enabled;
    }

    /**
     * Returns true if this is a synthetic test provider.
     */
    public boolean isSynthetic() {
        return adapterType == AdapterType.SYNTHETIC;
    }
}
