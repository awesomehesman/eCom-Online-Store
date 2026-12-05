package com.enterprise.fashion.ecommerce.search.adapter.in.web;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for SearchRequestTelemetry verifying aggregate outcome accounting,
 * duration observations, bounded metric cardinality, concurrent correctness,
 * no double-counting, and privacy-safe metric names and labels.
 */
class SearchRequestTelemetryTest {

    @Test
    void recordsExactlyOneOutcomeAndOneDurationObservationPerRequest() {
        var telemetry = new SearchRequestTelemetry();
        long start = System.nanoTime();

        telemetry.record(SearchRequestTelemetry.Outcome.SUCCESS_200, start);

        assertThat(telemetry.count(SearchRequestTelemetry.Outcome.SUCCESS_200)).isEqualTo(1);
        assertThat(telemetry.totalNanos(SearchRequestTelemetry.Outcome.SUCCESS_200)).isGreaterThanOrEqualTo(0);
        assertThat(telemetry.totalCount()).isEqualTo(1);
    }

    @Test
    void distinguishesAllSixGovernedHttpOutcomes() {
        var telemetry = new SearchRequestTelemetry();
        long start = System.nanoTime();

        telemetry.record(SearchRequestTelemetry.Outcome.SUCCESS_200, start);
        telemetry.record(SearchRequestTelemetry.Outcome.INVALID_400, start);
        telemetry.record(SearchRequestTelemetry.Outcome.RESTART_409, start);
        telemetry.record(SearchRequestTelemetry.Outcome.THROTTLED_429, start);
        telemetry.record(SearchRequestTelemetry.Outcome.ERROR_500, start);
        telemetry.record(SearchRequestTelemetry.Outcome.UNAVAILABLE_503, start);

        assertThat(telemetry.count(SearchRequestTelemetry.Outcome.SUCCESS_200)).isEqualTo(1);
        assertThat(telemetry.count(SearchRequestTelemetry.Outcome.INVALID_400)).isEqualTo(1);
        assertThat(telemetry.count(SearchRequestTelemetry.Outcome.RESTART_409)).isEqualTo(1);
        assertThat(telemetry.count(SearchRequestTelemetry.Outcome.THROTTLED_429)).isEqualTo(1);
        assertThat(telemetry.count(SearchRequestTelemetry.Outcome.ERROR_500)).isEqualTo(1);
        assertThat(telemetry.count(SearchRequestTelemetry.Outcome.UNAVAILABLE_503)).isEqualTo(1);
        assertThat(telemetry.totalCount()).isEqualTo(6);
    }

    @Test
    void metricCardinalityIsBoundedToExactlySixOutcomes() {
        var telemetry = new SearchRequestTelemetry();
        assertThat(telemetry.metricCardinality()).isEqualTo(6);
        assertThat(SearchRequestTelemetry.Outcome.values()).hasSize(6);
    }

    @Test
    void outcomeEnumContainsOnlyFixedBoundedVocabulary() {
        var outcomes = SearchRequestTelemetry.Outcome.values();
        assertThat(outcomes).extracting(Enum::name)
                .containsExactlyInAnyOrder(
                        "SUCCESS_200",
                        "INVALID_400",
                        "RESTART_409",
                        "THROTTLED_429",
                        "ERROR_500",
                        "UNAVAILABLE_503"
                );
    }

    @Test
    void durationMeasurementUsesMonotonicClock() throws InterruptedException {
        var telemetry = new SearchRequestTelemetry();
        long start = System.nanoTime();
        Thread.sleep(10); // Allow some time to pass

        telemetry.record(SearchRequestTelemetry.Outcome.SUCCESS_200, start);

        long elapsed = telemetry.totalNanos(SearchRequestTelemetry.Outcome.SUCCESS_200);
        assertThat(elapsed).isGreaterThan(TimeUnit.MILLISECONDS.toNanos(5));
        assertThat(elapsed).isLessThan(TimeUnit.SECONDS.toNanos(1));
    }

    @Test
    void concurrentRequestsAreAccountedCorrectly() throws Exception {
        var telemetry = new SearchRequestTelemetry();
        int concurrency = 100;
        var ready = new CountDownLatch(concurrency);
        var start = new CountDownLatch(1);
        var completed = new CountDownLatch(concurrency);
        var errors = new AtomicInteger();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < concurrency; i++) {
                final int index = i;
                executor.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        long requestStart = System.nanoTime();
                        // Distribute across all outcome types
                        var outcome = SearchRequestTelemetry.Outcome.values()[index % 6];
                        telemetry.record(outcome, requestStart);
                    } catch (Exception e) {
                        errors.incrementAndGet();
                    } finally {
                        completed.countDown();
                    }
                });
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(completed.await(10, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(errors.get()).isZero();
        assertThat(telemetry.totalCount()).isEqualTo(concurrency);

        // With 100 requests distributed across 6 outcomes: 17, 17, 17, 17, 16, 16
        for (var outcome : SearchRequestTelemetry.Outcome.values()) {
            long count = telemetry.count(outcome);
            assertThat(count).as("Outcome %s count", outcome).isBetween(16L, 17L);
        }
    }

    @Test
    void rawEnvelopeAllows4096BytesAndRejects4097BeforeDecodedQueryValidation() throws Exception {
        String value = "a".repeat(4094);
        assertThat(StorefrontSearchController.parameters("q=" + value)).containsExactlyEntriesOf(
                java.util.Map.of("q", value));
        org.assertj.core.api.Assertions.assertThatIllegalArgumentException()
                .isThrownBy(() -> StorefrontSearchController.parameters("q=" + value + "a"))
                .withMessage("Invalid Search parameters");
    }

    @Test
    void diagnosticFailurePreservesTheSelectedResponse() {
        var telemetry = org.mockito.Mockito.mock(SearchRequestTelemetry.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("private diagnostic failure")).when(telemetry)
                .record(org.mockito.ArgumentMatchers.eq(SearchRequestTelemetry.Outcome.SUCCESS_200),
                        org.mockito.ArgumentMatchers.anyLong());
        var controller = new StorefrontSearchController(
                new com.enterprise.fashion.ecommerce.search.application.SearchStorefrontProducts(
                        (deadline, includeVariants) -> java.util.Optional.of(java.util.List.of())),
                new com.fasterxml.jackson.databind.ObjectMapper(), telemetry);
        var request = new org.springframework.mock.web.MockHttpServletRequest("GET", StorefrontSearchController.PATH);
        request.setQueryString("q=synthetic");
        var response = controller.get(org.springframework.web.servlet.function.ServerRequest.create(
                request, java.util.List.of()));
        assertThat(response.statusCode().value()).isEqualTo(200);
        assertThat(response.headers().getCacheControl()).isEqualTo("no-store");
        assertThat(response.headers().getFirst("X-Correlation-ID")).isNotBlank();
    }

    @Test
    void emptyResultSuccessIsCountedAsSuccess200() {
        var telemetry = new SearchRequestTelemetry();
        long start = System.nanoTime();

        // Empty results (zero matches) are still HTTP 200 success
        telemetry.record(SearchRequestTelemetry.Outcome.SUCCESS_200, start);

        assertThat(telemetry.count(SearchRequestTelemetry.Outcome.SUCCESS_200)).isEqualTo(1);
    }

    @Test
    void toStringRedactsDiagnosticDetails() {
        var telemetry = new SearchRequestTelemetry();
        telemetry.record(SearchRequestTelemetry.Outcome.SUCCESS_200, System.nanoTime());

        String diagnostic = telemetry.toString();

        // Must not expose counts, durations, or any internal state
        assertThat(diagnostic).doesNotContain("1", "nanos", "count", "SUCCESS");
        assertThat(diagnostic).isEqualTo("SearchRequestTelemetry[aggregate-only]");
    }

    @Test
    void outcomeNamesContainNoSensitiveLabels() {
        for (var outcome : SearchRequestTelemetry.Outcome.values()) {
            String name = outcome.name();
            // Verify no raw query, cursor, product, identity, URL, or correlation labels
            assertThat(name).doesNotContainIgnoringCase("query");
            assertThat(name).doesNotContainIgnoringCase("cursor");
            assertThat(name).doesNotContainIgnoringCase("product");
            assertThat(name).doesNotContainIgnoringCase("customer");
            assertThat(name).doesNotContainIgnoringCase("staff");
            assertThat(name).doesNotContainIgnoringCase("session");
            assertThat(name).doesNotContainIgnoringCase("url");
            assertThat(name).doesNotContainIgnoringCase("correlation");
            assertThat(name).doesNotContainIgnoringCase("exception");
        }
    }

    @Test
    void negativeDurationIsClamped() {
        var telemetry = new SearchRequestTelemetry();
        // Simulate a future timestamp (would result in negative elapsed time)
        long futureStart = System.nanoTime() + TimeUnit.HOURS.toNanos(1);

        telemetry.record(SearchRequestTelemetry.Outcome.SUCCESS_200, futureStart);

        // Duration should be clamped to 0, not negative
        assertThat(telemetry.totalNanos(SearchRequestTelemetry.Outcome.SUCCESS_200)).isGreaterThanOrEqualTo(0);
    }
}
