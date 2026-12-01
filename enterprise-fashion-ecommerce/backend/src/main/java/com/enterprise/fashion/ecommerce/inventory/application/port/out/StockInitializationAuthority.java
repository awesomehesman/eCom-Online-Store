package com.enterprise.fashion.ecommerce.inventory.application.port.out;

import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;

/** Trusted boundaries for the isolated composition. No positive production provider. */
public interface StockInitializationAuthority {
    enum Action { INITIALIZE, RECONCILE }
    enum LocationStatus { ELIGIBLE, UNKNOWN, INELIGIBLE, UNAVAILABLE }
    enum Currentness { CURRENT, STALE, REVOKED, UNKNOWN }
    enum ApprovalRequirement { REQUIRED, NOT_REQUIRED, UNRESOLVED }

    record Intent(UUID operation, Stock stock, String correlation) {
        public Intent {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(stock);
            if (!valid(correlation)) throw new IllegalArgumentException("Stock correlation required");
        }
    }

    record LocationEvidence(String location, LocationStatus status, String reference) {
        public boolean matches(String expected) {
            return expected.equals(location) && status == LocationStatus.ELIGIBLE && valid(reference);
        }
    }

    @FunctionalInterface
    interface Locations {
        LocationEvidence observe(String location);
    }

    record Context(Action action, Intent intent, ConfirmedAssociation product, LocationEvidence location) {}
    sealed interface Decision permits Authorized, Denied, Invalid, Unavailable {}
    record Denied() implements Decision {}
    record Invalid() implements Decision {}
    record Unavailable() implements Decision {}

    record Approval(UUID principal, boolean eligible, Currentness currentness, String reference, String decision) {}
    record Authorized(Context context, UUID principal, Currentness currentness, String assignment, String assurance,
            String decision, ApprovalRequirement approvalRequirement, Approval approval) implements Decision {
        public boolean permits(Context expected) {
            if (!expected.equals(context) || principal == null || currentness != Currentness.CURRENT
                    || !valid(assignment) || !valid(assurance) || !valid(decision) || approvalRequirement == null) {
                return false;
            }
            return switch (approvalRequirement) {
                case UNRESOLVED -> false;
                case NOT_REQUIRED -> approval == null;
                case REQUIRED -> approval != null && approval.principal() != null
                        && !principal.equals(approval.principal()) && approval.eligible()
                        && approval.currentness() == Currentness.CURRENT && valid(approval.reference())
                        && decision.equals(approval.decision());
            };
        }
    }

    Decision authorize(Context context);

    private static boolean valid(String reference) {
        return reference != null && reference.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
    }
}
