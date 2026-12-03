package com.enterprise.fashion.ecommerce.pricing.application.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ControlledFinalPriceTest {
    private static final ControlledFinalPrice.Subject COAT = new ControlledFinalPrice.Subject("coat", "medium");
    private static final ControlledFinalPrice.Item QUANTITY = new ControlledFinalPrice.Item(COAT, 3);
    private static final ControlledFinalPrice.Delivery ELIGIBLE = new ControlledFinalPrice.Delivery(true, "fixture-delivery-v1");

    @Test
    void calculatesExactFixtureTotalAndPreservesEvidenceChangesAtSameAmount() {
        var source = new AtomicReference<>("revision-1");
        var pricing = new ControlledFinalPrice(subject -> new ControlledFinalPrice.CurrentBasePrice(
                subject, "published", source.get(), new BigDecimal("12.35")));
        var quote = pricing.calculate(List.of(QUANTITY), ELIGIBLE);
        assertThat(quote.policy()).isEqualTo("CONTROLLED-COMMERCIAL-V1");
        assertThat(quote.currency()).isEqualTo("ZAR");
        assertThat(quote.payable()).isEqualTo(new BigDecimal("37.05"));
        assertThat(quote.tax()).isEqualTo(new BigDecimal("0.00"));
        assertThat(quote.deliveryCharge()).isEqualTo(new BigDecimal("0.00"));
        assertThat(quote.discounts()).isEqualTo(ControlledFinalPrice.Applicability.NOT_APPLICABLE);
        source.set("revision-2");
        var updated = pricing.calculate(List.of(QUANTITY), ELIGIBLE);
        assertThat(updated.payable()).isEqualTo(quote.payable());
        assertThat(updated).isNotEqualTo(quote);
    }

    @Test
    void rejectsUnsupportedPrecisionAndUnavailableDelivery() {
        var pricing = new ControlledFinalPrice(subject -> new ControlledFinalPrice.CurrentBasePrice(
                subject, "published", "revision", new BigDecimal("12.345")));
        assertThatThrownBy(() -> pricing.calculate(List.of(QUANTITY), ELIGIBLE))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("precision");
        assertThatThrownBy(() -> pricing.calculate(List.of(QUANTITY), new ControlledFinalPrice.Delivery(false, "fixture")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("delivery eligibility");
    }
}
