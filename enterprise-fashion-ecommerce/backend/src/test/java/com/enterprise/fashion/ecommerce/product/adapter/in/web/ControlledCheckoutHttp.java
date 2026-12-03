package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Attempt;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Context;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Status;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@TestComponent
@RestController
final class ControlledCheckoutHttp {
    private final ControlledCartHttp access;
    private final ControlledCheckout checkout;

    ControlledCheckoutHttp(ControlledCartHttp access, ControlledCheckout checkout) {
        this.access = access;
        this.checkout = checkout;
    }

    @PostMapping("/api/v1/checkout")
    ResponseEntity<?> operation(HttpServletRequest request) {
        var owner = access.owner(request);
        if (owner == null || !access.sameOrigin(request)) return ControlledCartHttp.problem(request, 404);
        try {
            JsonNode body = access.body(request);
            UUID cart = id(body, "cartId");
            // The Checkout scope is independently bound to the Cart returned by the trusted grant.
            if (!access.matchesCart(owner, cart)) return ControlledCartHttp.problem(request, 404);
            var context = new Context(owner.id(), cart);
            String action = ControlledCartHttp.string(body, "action");
            Attempt response = switch (action) {
                case "OBSERVE" -> {
                    if (body.size() == 2) yield checkout.active(context).orElse(null);
                    requireSize(body, 4);
                    UUID checkoutId = id(body, "checkoutId");
                    UUID initiation = id(body, "initiationId");
                    yield checkout.inspect(context, checkoutId, initiation);
                }
                case "INITIATE" -> {
                    requireSize(body, 4);
                    yield checkout.initiate(context, id(body, "operationId"), revision(body));
                }
                case "ACKNOWLEDGE" -> {
                    requireSize(body, 6);
                    checkout.requireInitiation(context, id(body, "checkoutId"), id(body, "initiationId"));
                    yield checkout.acknowledge(context, id(body, "checkoutId"), revision(body), id(body, "quote"));
                }
                case "CANCEL" -> {
                    requireSize(body, 5);
                    checkout.requireInitiation(context, id(body, "checkoutId"), id(body, "initiationId"));
                    yield checkout.cancel(context, id(body, "checkoutId"), revision(body));
                }
                default -> throw new IllegalArgumentException("Unsupported Checkout action");
            };
            return ControlledCartHttp.ok(request, new Observation(cart, action,
                    body.has("revision") ? revision(body) : null,
                    body.has("quote") ? id(body, "quote") : null,
                    response == null ? null : WireAttempt.from(response)));
        } catch (ControlledCheckout.Absent missing) {
            return ControlledCartHttp.problem(request, 404);
        } catch (ControlledCheckout.Conflict conflict) {
            String id = ProductCatalogueController.correlation(request);
            return ResponseEntity.status(409).headers(ProductCatalogueController.headers(id))
                    .contentType(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON)
                    .body(java.util.Map.of("type", "about:blank", "title", "Conflict", "status", 409, "correlationId", id));
        } catch (IllegalArgumentException | IOException malformed) {
            return ControlledCartHttp.problem(request, 400);
        } catch (RuntimeException uncertainty) {
            return ControlledCartHttp.problem(request, 503);
        }
    }

    private static void requireSize(JsonNode body, int count) {
        if (body.size() != count) throw new IllegalArgumentException("Unexpected Checkout field");
    }

    private static UUID id(JsonNode body, String field) {
        return ControlledCartHttp.exactUuid(ControlledCartHttp.string(body, field));
    }

    private static long revision(JsonNode body) {
        var revision = body.path("revision");
        if (!revision.isIntegralNumber() || !revision.canConvertToLong() || revision.longValue() < 0
                || revision.longValue() > 9_007_199_254_740_991L) throw new IllegalArgumentException("Invalid revision");
        return revision.longValue();
    }

    record Observation(UUID cartId, String action, Long requestRevision, UUID requestQuote, WireAttempt attempt) {}
    record WireLine(String productId, String variantId, int quantity, String basePrice) {}
    record WireAttempt(UUID id, UUID initiationId, long cartRevision, long revision, Status status, ControlledCheckout.Reason reason, UUID quote, List<WireLine> lines) {
        static WireAttempt from(Attempt attempt) {
            boolean show = attempt.status() == Status.ACKNOWLEDGEMENT_REQUIRED || attempt.status() == Status.READY;
            return new WireAttempt(attempt.id(), attempt.initiation(), attempt.cartRevision(), attempt.revision(), attempt.status(), attempt.reason(),
                    (show || attempt.status() == Status.RESERVING) ? attempt.quote() : null,
                    attempt.lines().stream().map(line -> new WireLine(line.item().product(), line.item().variant(),
                            line.item().quantity(), show ? line.commercial().amount().toPlainString() : null)).toList());
        }
    }
}
