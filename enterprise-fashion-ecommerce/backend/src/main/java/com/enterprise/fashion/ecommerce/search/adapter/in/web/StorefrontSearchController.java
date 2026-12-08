package com.enterprise.fashion.ecommerce.search.adapter.in.web;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.enterprise.fashion.ecommerce.search.application.SearchStorefrontProducts;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/** Registered explicitly by isolated runtime composition. */
public final class StorefrontSearchController {
    public static final String PATH = "/api/v1/search/products";
    private static final java.util.Set<String> PARAMETERS = java.util.Set.of("q", "size", "colour", "sort", "pageSize",
            "cursor", "minPrice", "maxPrice", "currency", "categoryId");
    private final SearchStorefrontProducts search;
    private final ObjectMapper json;
    private final SearchAdmissionControl admission = new SearchAdmissionControl();
    private final SearchRequestTelemetry telemetry;

    public StorefrontSearchController(SearchStorefrontProducts search, ObjectMapper json) {
        this(search, json, new SearchRequestTelemetry());
    }

    public StorefrontSearchController(SearchStorefrontProducts search, ObjectMapper json,
            SearchRequestTelemetry telemetry) {
        this.search = search;
        this.json = json;
        this.telemetry = telemetry;
    }

    /** Returns the telemetry instance for qualification assertions. */
    public SearchRequestTelemetry telemetry() {
        return telemetry;
    }

    public ServerResponse get(ServerRequest request) {
        long startNanos = System.nanoTime();
        long deadline = startNanos + TimeUnit.MILLISECONDS.toNanos(500);
        // Caller-selected values may encode the search term or cursor even when syntax is valid.
        String correlation = UUID.randomUUID().toString();
        String raw = request.servletRequest().getQueryString();
        var selected = admission.execute(deadline, () -> read(raw, deadline, correlation), rejected -> switch (rejected) {
            case BUSY -> problem(429, "Too Many Requests", "SEARCH_THROTTLED", correlation);
            case DEADLINE -> unavailable(correlation);
            case ERROR -> error(correlation);
        });
        // Record the selected response on the caller, even if a timed-out worker is still cleaning up.
        try {
            var outcome = switch (selected.statusCode().value()) {
                case 200 -> SearchRequestTelemetry.Outcome.SUCCESS_200;
                case 400 -> SearchRequestTelemetry.Outcome.INVALID_400;
                case 409 -> SearchRequestTelemetry.Outcome.RESTART_409;
                case 429 -> SearchRequestTelemetry.Outcome.THROTTLED_429;
                case 500 -> SearchRequestTelemetry.Outcome.ERROR_500;
                case 503 -> SearchRequestTelemetry.Outcome.UNAVAILABLE_503;
                default -> throw new IllegalStateException("Ungoverned Search outcome");
            };
            telemetry.record(outcome, startNanos);
        } catch (RuntimeException ignored) {
            // Preserve the selected response and keep diagnostic failures free of request data.
        }
        return selected;
    }

    private ServerResponse read(String raw, long deadline, String correlation) {
        Map<String, String> parameters;
        int pageSize;
        try {
            parameters = parameters(raw);
            String value = parameters.getOrDefault("pageSize", "20");
            if (!value.matches("[0-9]{1,10}")) throw new IllegalArgumentException("Invalid Search page size");
            pageSize = Integer.parseInt(value);
        } catch (IllegalArgumentException | CharacterCodingException invalid) {
            return invalid(correlation);
        }
        return switch (search.search(parameters.get("q"), parameters.get("size"), parameters.get("colour"),
                parameters.get("sort"), parameters.get("minPrice"), parameters.get("maxPrice"),
                parameters.get("currency"), parameters.get("categoryId"), pageSize, parameters.get("cursor"), deadline)) {
            case SearchStorefrontProducts.Page page -> page(page, deadline, correlation);
            case SearchStorefrontProducts.Failure failure -> switch (failure) {
                case INVALID -> invalid(correlation);
                case RESTART -> problem(409, "Conflict", "SEARCH_RESTART_REQUIRED", correlation);
                case UNAVAILABLE -> unavailable(correlation);
                case ERROR -> error(correlation);
            };
        };
    }

    private ServerResponse page(SearchStorefrontProducts.Page page, long deadline, String correlation) {
        try {
            long started = System.nanoTime();
            byte[] encoded = json.writeValueAsBytes(page);
            search.measure(SearchStorefrontProducts.Phase.ENCODING, started);
            if (encoded.length > 64 * 1024 || deadline - System.nanoTime() <= 0) return unavailable(correlation);
            return response(200, correlation).contentType(MediaType.APPLICATION_JSON).body(encoded);
        } catch (JsonProcessingException failed) {
            return error(correlation);
        }
    }

    static Map<String, String> parameters(String raw) throws CharacterCodingException {
        if (raw == null || raw.length() > 4096) throw new IllegalArgumentException("Invalid Search parameters");
        var result = new HashMap<String, String>();
        for (String pair : raw.split("&", -1)) {
            int separator = pair.indexOf('=');
            if (separator < 1) throw new IllegalArgumentException("Invalid Search parameter");
            String key = decode(pair.substring(0, separator));
            if (!PARAMETERS.contains(key)) {
                throw new IllegalArgumentException("Unsupported Search parameter");
            }
            if (result.putIfAbsent(key, decode(pair.substring(separator + 1))) != null) {
                throw new IllegalArgumentException("Duplicate Search parameter");
            }
        }
        return result;
    }

    private static String decode(String raw) throws CharacterCodingException {
        var bytes = new ByteArrayOutputStream(raw.length());
        for (int index = 0; index < raw.length(); index++) {
            char value = raw.charAt(index);
            if (value == '%') {
                if (index + 2 >= raw.length()) throw new IllegalArgumentException("Invalid percent encoding");
                int high = hex(raw.charAt(++index));
                int low = hex(raw.charAt(++index));
                bytes.write(high * 16 + low);
            } else if (value < 128) {
                bytes.write(value == '+' ? ' ' : value);
            } else {
                throw new IllegalArgumentException("Invalid raw query encoding");
            }
        }
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
    }

    private static int hex(char value) {
        int digit = value < 128 ? Character.digit(value, 16) : -1;
        if (digit < 0) throw new IllegalArgumentException("Invalid percent encoding");
        return digit;
    }

    private ServerResponse invalid(String correlation) {
        return problem(400, "Bad Request", "INVALID_SEARCH_REQUEST", correlation);
    }

    private ServerResponse unavailable(String correlation) {
        return problem(503, "Service Unavailable", "SEARCH_UNAVAILABLE", correlation);
    }

    private ServerResponse error(String correlation) {
        return problem(500, "Internal Server Error", "SEARCH_ERROR", correlation);
    }

    private ServerResponse problem(int status, String title, String code, String correlation) {
        return response(status, correlation).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(Map.of("type", "about:blank", "title", title, "status", status,
                        "code", code, "correlationId", correlation));
    }

    private ServerResponse.BodyBuilder response(int status, String correlation) {
        return ServerResponse.status(status).header("Cache-Control", "no-store")
                .header("X-Correlation-ID", correlation).header("Referrer-Policy", "no-referrer");
    }
}
