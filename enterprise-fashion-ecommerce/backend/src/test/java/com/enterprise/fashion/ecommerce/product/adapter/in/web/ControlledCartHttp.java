package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.enterprise.fashion.ecommerce.cart.application.ControlledCart;
import com.enterprise.fashion.ecommerce.cart.application.ControlledCart.*;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test-runtime transport. The fixture owner is never accepted from the browser. */
@TestComponent
@RestController
final class ControlledCartHttp {
    private static final String PATH = "/api/v1/cart";
    private static final String COOKIE = "__Host-controlled-cart";
    private final ControlledCart cart;
    private final ObjectMapper json;
    private final String origin;
    private final Map<UUID, Owner> grants = new ConcurrentHashMap<>();
    private final Owner fixtureOwner = new Owner(UUID.randomUUID());
    private final Clock clock;
    private final Instant bootstrapExpiresAt;
    private String bootstrapSecret;

    ControlledCartHttp(ControlledCart cart, ObjectMapper json, String origin, String bootstrapSecret,
            Duration bootstrapLifetime, Clock clock) {
        this.cart = cart;
        this.json = json;
        this.origin = origin;
        this.clock = Objects.requireNonNull(clock);
        if ((bootstrapSecret == null) != (bootstrapLifetime == null)
                || (bootstrapLifetime != null && (bootstrapLifetime.isZero() || bootstrapLifetime.isNegative()))) {
            throw new IllegalArgumentException("Enabled Cart bootstrap requires an explicit positive fixture lifetime");
        }
        this.bootstrapSecret = bootstrapSecret;
        this.bootstrapExpiresAt = bootstrapLifetime == null ? null : clock.instant().plus(bootstrapLifetime);
    }

    @GetMapping(PATH)
    ResponseEntity<?> read(HttpServletRequest request, CsrfToken csrf) {
        csrf.getToken();
        var owner = owner(request);
        if (owner == null) return problem(request, 404);
        if (!request.getParameterMap().isEmpty()) return problem(request, 400);
        try {
            var snapshot = cart.read(owner);
            return snapshot == null ? problem(request, 404) : ok(request, snapshot);
        } catch (RuntimeException failure) {
            return problem(request, 503);
        }
    }

    @PostMapping(PATH + "/bootstrap")
    synchronized ResponseEntity<?> bootstrap(HttpServletRequest request) {
        if (!sameOrigin(request) || bootstrapSecret == null || owner(request) != null) return problem(request, 404);
        try {
            JsonNode body = body(request);
            if (body.size() != 1 || !body.path("secret").isTextual()
                    || !MessageDigest.isEqual(bootstrapSecret.getBytes(StandardCharsets.UTF_8),
                    body.path("secret").textValue().getBytes(StandardCharsets.UTF_8))) return problem(request, 404);
            if (!clock.instant().isBefore(bootstrapExpiresAt)) {
                bootstrapSecret = null;
                return problem(request, 404);
            }
            // Consume under the handler monitor before provisioning. An uncertain provision
            // never grants access or makes the same bootstrap code usable again.
            bootstrapSecret = null;
            var snapshot = cart.provision(fixtureOwner);
            UUID token = UUID.randomUUID();
            grants.put(token, fixtureOwner);
            String cookie = ResponseCookie.from(COOKIE, token.toString()).path("/").httpOnly(true)
                    .secure(true).sameSite("Strict").build().toString();
            return ResponseEntity.ok().headers(ProductCatalogueController.headers(correlation(request)))
                    .header(HttpHeaders.SET_COOKIE, cookie).contentType(MediaType.APPLICATION_JSON).body(snapshot);
        } catch (IOException | IllegalArgumentException malformed) {
            return problem(request, 400);
        } catch (RuntimeException failure) {
            return problem(request, 503);
        }
    }

    @PostMapping({PATH + "/operations", PATH + "/reconcile"})
    ResponseEntity<?> operation(HttpServletRequest request) {
        var owner = owner(request);
        if (owner == null || !sameOrigin(request)) return problem(request, 404);
        final Intent intent;
        final UUID expectedCart;
        try {
            JsonNode body = body(request);
            if (body.size() != 7 || !body.path("revision").isIntegralNumber()
                    || !body.path("revision").canConvertToLong() || !body.path("quantity").isIntegralNumber()
                    || !body.path("quantity").canConvertToInt()) return problem(request, 400);
            expectedCart = exactUuid(string(body, "cartId"));
            intent = new Intent(exactUuid(string(body, "operationId")), body.path("revision").longValue(),
                    Action.valueOf(string(body, "action")), new Subject(string(body, "productId"),
                    string(body, "variantId")), body.path("quantity").intValue());
        } catch (IOException | IllegalArgumentException malformed) {
            return problem(request, 400);
        }
        try {
            var bound = cart.read(owner);
            if (bound == null || !bound.cartId().equals(expectedCart)) return problem(request, 404);
            Outcome outcome = request.getRequestURI().endsWith("/reconcile")
                    ? cart.reconcile(owner, intent) : cart.mutate(owner, intent);
            return ok(request, Map.of("cartId", expectedCart, "operationId", intent.operationId(), "outcome", outcome));
        } catch (RuntimeException failure) {
            return problem(request, 503);
        }
    }

    static String string(JsonNode body, String key) {
        if (!body.path(key).isTextual()) throw new IllegalArgumentException("Invalid Cart field");
        return body.path(key).textValue();
    }

    JsonNode body(HttpServletRequest request) throws IOException {
        if (!request.getParameterMap().isEmpty() || request.getContentType() == null
                || !MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(request.getContentType()))) {
            throw new IllegalArgumentException("Invalid Cart request");
        }
        var text = new StringBuilder();
        var buffer = new char[512];
        try (var reader = request.getReader()) {
            for (int count; (count = reader.read(buffer)) != -1;) {
                if (text.length() + count > 4096) throw new IllegalArgumentException("Cart body exceeds limit");
                text.append(buffer, 0, count);
            }
        }
        JsonNode body = json.reader().with(StreamReadFeature.STRICT_DUPLICATE_DETECTION.mappedFeature())
                .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(text.toString());
        if (!body.isObject()) throw new IllegalArgumentException("Expected Cart object");
        return body;
    }

    Owner owner(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        var matching = Arrays.stream(cookies).filter(cookie -> COOKIE.equals(cookie.getName())).toList();
        if (matching.size() != 1) return null;
        try {
            return grants.get(exactUuid(matching.getFirst().getValue()));
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    static UUID exactUuid(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw new IllegalArgumentException("Invalid Cart identifier");
        return id;
    }

    boolean matchesCart(Owner owner, UUID cartId) {
        var snapshot = cart.read(owner);
        return snapshot != null && snapshot.cartId().equals(cartId);
    }

    boolean sameOrigin(HttpServletRequest request) {
        return origin != null && origin.equals(request.getHeader("Origin"));
    }

    static ResponseEntity<?> ok(HttpServletRequest request, Object value) {
        return ResponseEntity.ok().headers(ProductCatalogueController.headers(correlation(request)))
                .contentType(MediaType.APPLICATION_JSON).body(value);
    }
    static ResponseEntity<?> problem(HttpServletRequest request, int status) {
        return ProductCatalogueController.problem(status, correlation(request));
    }
    private static String correlation(HttpServletRequest request) {
        return ProductCatalogueController.correlation(request);
    }
}
