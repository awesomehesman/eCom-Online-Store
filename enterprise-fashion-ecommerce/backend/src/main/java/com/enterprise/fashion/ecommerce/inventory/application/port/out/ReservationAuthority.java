package com.enterprise.fashion.ecommerce.inventory.application.port.out;

import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPolicyPort.Policy;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Approval;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.ApprovalRequirement;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Currentness;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.LocationEvidence;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import com.enterprise.fashion.ecommerce.inventory.domain.model.StockReservation;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;

@FunctionalInterface
public interface ReservationAuthority {
    enum Action { RESERVE, RELEASE }
    enum Use { MUTATE, RECONCILE }

    record Intent(UUID operation, Action action, UUID reservation, Resource resource, String checkout,
            long quantity, String correlation) {
        public Intent {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(action);
            Objects.requireNonNull(reservation);
            Objects.requireNonNull(resource);
            if (quantity <= 0 || !StockReservation.safeReference(checkout)
                    || !StockReservation.safeReference(correlation)) throw new IllegalArgumentException("Invalid reservation intent");
        }
    }

    record Context(Use use, Intent intent, ConfirmedAssociation product, LocationEvidence location, Policy policy) {}
    sealed interface Decision permits Grant, Denied, Unavailable, Invalid {}
    record Denied() implements Decision {}
    record Unavailable() implements Decision {}
    record Invalid() implements Decision {}

    record Grant(Context context, UUID actor, Currentness currentness, String assignment, String assurance,
            String decision, ApprovalRequirement approvalRequirement, Approval approval) implements Decision {
        public boolean permits(Context expected) {
            if (!expected.equals(context) || actor == null || currentness != Currentness.CURRENT
                    || !StockReservation.safeReference(assignment) || !StockReservation.safeReference(assurance)
                    || !StockReservation.safeReference(decision) || approvalRequirement == null) return false;
            return switch (approvalRequirement) {
                case NOT_REQUIRED -> approval == null;
                case UNRESOLVED -> false;
                case REQUIRED -> approval != null && approval.principal() != null && !actor.equals(approval.principal())
                        && approval.eligible() && approval.currentness() == Currentness.CURRENT
                        && StockReservation.safeReference(approval.reference()) && decision.equals(approval.decision());
            };
        }
    }

    Decision authorize(Context context);
}
