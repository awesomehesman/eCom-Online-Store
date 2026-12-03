package com.enterprise.fashion.ecommerce.pricing.application.api;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Pricing-owned calculation for the explicitly authorized non-financial fixture. */
public final class ControlledFinalPrice {
    public static final String POLICY = "CONTROLLED-COMMERCIAL-V1";
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    public record Subject(String product, String variant) {
        public Subject {
            if (product == null || product.isBlank() || variant == null || variant.isBlank()) {
                throw new IllegalArgumentException("Exact Product and Variant required");
            }
        }
    }

    public record CurrentBasePrice(Subject subject, String productEvidence, String priceEvidence, BigDecimal amount) {
        public CurrentBasePrice {
            Objects.requireNonNull(subject);
            if (productEvidence == null || productEvidence.isBlank() || priceEvidence == null || priceEvidence.isBlank()) {
                throw new IllegalArgumentException("Current Product and Base Price evidence required");
            }
            amount = exactPositiveAmount(amount);
        }
    }

    public record Item(Subject subject, int quantity) {
        public Item {
            Objects.requireNonNull(subject);
            if (quantity <= 0) throw new IllegalArgumentException("Positive quantity required");
        }
    }

    public record Delivery(boolean eligible, String evidence) {}

    public record Line(Subject subject, int quantity, String productEvidence, String priceEvidence,
            BigDecimal unitPrice, BigDecimal amount) {}

    public enum Applicability { NOT_APPLICABLE, SYNTHETIC_ZERO }

    public record Quote(String policy, String currency, List<Line> lines, String deliveryEvidence,
            Applicability discounts, Applicability promotions, Applicability vouchers,
            Applicability taxTreatment, BigDecimal tax, Applicability deliveryTreatment, BigDecimal deliveryCharge,
            BigDecimal subtotal, BigDecimal payable) {
        public Quote {
            lines = List.copyOf(lines);
        }
    }

    @FunctionalInterface
    public interface CurrentPrices {
        CurrentBasePrice observe(Subject subject);
    }

    private final CurrentPrices prices;

    public ControlledFinalPrice(CurrentPrices prices) {
        this.prices = Objects.requireNonNull(prices);
    }

    public Quote calculate(List<Item> items, Delivery delivery) {
        if (items == null || items.isEmpty() || delivery == null || !delivery.eligible()
                || delivery.evidence() == null || delivery.evidence().isBlank()) {
            throw new IllegalArgumentException("Purchase lines and current synthetic delivery eligibility required");
        }
        var subjects = new HashSet<Subject>();
        List<Line> lines = items.stream().map(item -> {
            if (!subjects.add(item.subject())) throw new IllegalArgumentException("Duplicate commercial line");
            var current = prices.observe(item.subject());
            if (current == null || !item.subject().equals(current.subject())) {
                throw new IllegalArgumentException("Current authoritative Base Price unavailable");
            }
            var amount = exactPositiveAmount(current.amount().multiply(BigDecimal.valueOf(item.quantity())));
            return new Line(item.subject(), item.quantity(), current.productEvidence(), current.priceEvidence(),
                    current.amount(), amount);
        }).toList();
        var subtotal = exactPositiveAmount(lines.stream().map(Line::amount).reduce(ZERO, BigDecimal::add));
        return new Quote(POLICY, "ZAR", lines, delivery.evidence(), Applicability.NOT_APPLICABLE,
                Applicability.NOT_APPLICABLE, Applicability.NOT_APPLICABLE, Applicability.SYNTHETIC_ZERO, ZERO,
                Applicability.SYNTHETIC_ZERO, ZERO, subtotal, subtotal);
    }

    private static BigDecimal exactPositiveAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2) {
            throw new IllegalArgumentException("Unsupported ZAR amount or precision");
        }
        var exact = amount.setScale(2, RoundingMode.UNNECESSARY);
        if (exact.precision() > 12) throw new IllegalArgumentException("ZAR amount exceeds storage precision");
        return exact;
    }
}
