package com.enterprise.fashion.ecommerce.search.adapter.in.web;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Aggregate Search outcome and duration telemetry using bounded fixed-vocabulary counters.
 * An explicitly composed, in-process diagnostic sink for the controlled Search runtime.
 * An authorized internal composition can retain the injected instance and read
 * per-outcome counts and durations. The sink exposes no network interface.
 *
 * <p>Privacy constraints from BSRCH-REQ-043:
 * <ul>
 *   <li>No raw or normalized query text in metric dimensions</li>
 *   <li>No cursor content in metric dimensions</li>
 *   <li>No product identifiers in metric dimensions</li>
 *   <li>No customer, staff, or session identity</li>
 *   <li>No request URLs or correlation IDs as metric labels</li>
 *   <li>No arbitrary exception messages</li>
 *   <li>No unbounded or user-controlled labels</li>
 * </ul>
 *
 * <p>Correlation remains separate safe diagnostic evidence in response headers and logs.
 *
 * <p>Duration measurement uses {@link System#nanoTime()} as a monotonic clock.
 * The measurement boundary is handler entry to response outcome determination,
 * excluding upstream transport, TLS handshake, and response body transmission.
 */
public final class SearchRequestTelemetry {
    /** Fixed bounded outcome vocabulary matching approved HTTP status codes. */
    public enum Outcome {
        /** 200 success, including empty results. */
        SUCCESS_200,
        /** 400 invalid request. */
        INVALID_400,
        /** 409 restart required. */
        RESTART_409,
        /** 429 throttled. */
        THROTTLED_429,
        /** 500 unexpected failure. */
        ERROR_500,
        /** 503 unavailable. */
        UNAVAILABLE_503
    }

    private final Map<Outcome, LongAdder> outcomeCounters;
    private final Map<Outcome, LongAdder> durationNanosTotal;

    public SearchRequestTelemetry() {
        outcomeCounters = new EnumMap<>(Outcome.class);
        durationNanosTotal = new EnumMap<>(Outcome.class);
        for (Outcome outcome : Outcome.values()) {
            outcomeCounters.put(outcome, new LongAdder());
            durationNanosTotal.put(outcome, new LongAdder());
        }
    }

    /**
     * Records exactly one outcome and one duration observation for a completed request.
     * This method is thread-safe and must be called exactly once per HTTP request,
     * immediately after the outcome is determined but before the response is sent.
     *
     * <p>Late worker completion after timeout must NOT call this method again;
     * the timeout outcome has already been recorded.
     *
     * @param outcome the fixed-vocabulary outcome classification
     * @param startNanos the handler entry timestamp from {@link System#nanoTime()}
     */
    public void record(Outcome outcome, long startNanos) {
        long elapsedNanos = System.nanoTime() - startNanos;
        outcomeCounters.get(outcome).increment();
        durationNanosTotal.get(outcome).add(Math.max(0, elapsedNanos));
    }

    /**
     * Returns the count of completed requests for the specified outcome.
     * An internal reader can sample these concurrent aggregates.
     */
    public long count(Outcome outcome) {
        return outcomeCounters.get(outcome).sum();
    }

    /**
     * Returns the total elapsed nanoseconds for all requests with the specified outcome.
     * An internal reader can sample these concurrent aggregates.
     */
    public long totalNanos(Outcome outcome) {
        return durationNanosTotal.get(outcome).sum();
    }

    /**
     * Returns total request count across all outcomes.
     * An internal reader can sample these concurrent aggregates.
     */
    public long totalCount() {
        long total = 0;
        for (Outcome outcome : Outcome.values()) {
            total += outcomeCounters.get(outcome).sum();
        }
        return total;
    }

    /**
     * Returns metric cardinality (number of distinct outcome dimensions).
     * This is bounded at compile time to exactly 6 outcomes.
     */
    public int metricCardinality() {
        return Outcome.values().length;
    }

    @Override
    public String toString() {
        return "SearchRequestTelemetry[aggregate-only]";
    }
}
