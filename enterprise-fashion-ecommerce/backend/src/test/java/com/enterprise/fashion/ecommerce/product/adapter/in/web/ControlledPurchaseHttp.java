package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import java.io.IOException;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Context;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@TestComponent
@RestController
final class ControlledPurchaseHttp {
    private final ControlledCartHttp access;
    private final ControlledPurchaseFixture purchase;

    ControlledPurchaseHttp(ControlledCartHttp access, ControlledPurchaseFixture purchase) {
        this.access = access;
        this.purchase = purchase;
    }

    @PostMapping("/api/v1/purchase")
    ResponseEntity<?> operation(HttpServletRequest request) {
        var owner = access.owner(request);
        if (owner == null || !access.sameOrigin(request)) return ControlledCartHttp.problem(request, 404);
        try {
            var body = access.body(request);
            var cart = id(body, "cartId");
            if (!access.matchesCart(owner, cart)) return ControlledCartHttp.problem(request, 404);
            var context = new Context(owner.id(), cart);
            var checkout = id(body, "checkoutId");
            String action = ControlledCartHttp.string(body, "action");
            UUID operation = null;
            Long revision = null;
            String acknowledgement = null;
            ControlledPurchaseFixture.Review review = null;
            ControlledPurchaseFixture.Result result = null;
            switch (action) {
                case "REVIEW" -> {
                    requireSize(body, 4);
                    revision = revision(body);
                    review = purchase.review(context, checkout, revision);
                }
                case "SUBMIT" -> {
                    requireSize(body, 6);
                    operation = id(body, "operationId");
                    revision = revision(body);
                    acknowledgement = ControlledCartHttp.string(body, "acknowledgement");
                    if (!acknowledgement.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid evidence");
                    result = purchase.submit(context, checkout, revision, operation, acknowledgement);
                }
                case "OBSERVE" -> {
                    requireSize(body, 4);
                    operation = id(body, "operationId");
                    result = purchase.observe(context, checkout, operation);
                }
                default -> throw new IllegalArgumentException("Unsupported purchase action");
            }
            return ControlledCartHttp.ok(request, new Envelope(action, cart, checkout, operation, revision, acknowledgement,
                    review, result));
        } catch (ControlledCheckout.Absent concealed) {
            return ControlledCartHttp.problem(request, 404);
        } catch (ControlledCheckout.Conflict conflict) {
            return ControlledCartHttp.problem(request, 409);
        } catch (IOException | IllegalArgumentException invalid) {
            return ControlledCartHttp.problem(request, 400);
        } catch (RuntimeException uncertain) {
            return ControlledCartHttp.problem(request, 503);
        }
    }

    private static void requireSize(JsonNode body, int size) {
        if (body.size() != size) throw new IllegalArgumentException("Unexpected purchase field");
    }

    private static UUID id(JsonNode body, String field) {
        return ControlledCartHttp.exactUuid(ControlledCartHttp.string(body, field));
    }

    private static long revision(JsonNode body) {
        var value = body.path("revision");
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 0
                || value.asLong() > 9_007_199_254_740_991L) throw new IllegalArgumentException("Invalid revision");
        return value.asLong();
    }

    private record Envelope(String action, UUID cartId, UUID checkoutId, UUID operationId, Long revision,
            String acknowledgement, ControlledPurchaseFixture.Review review, ControlledPurchaseFixture.Result result) {}
}
