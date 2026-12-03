package com.enterprise.fashion.ecommerce.inventory.application.port.out;

import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery.Request;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Approval;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.ApprovalRequirement;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Currentness;
import com.enterprise.fashion.ecommerce.inventory.domain.model.StockReservation;

@FunctionalInterface
public interface ReservationRecoveryAuthority {
    record Grant(Request request, UUID actor, Currentness currentness, String assignment, String assurance,
            String decision, ApprovalRequirement approvalRequirement, Approval approval) {
        public boolean permits(Request expected) {
            if (!expected.equals(request) || actor == null || currentness != Currentness.CURRENT
                    || !StockReservation.safeReference(assignment) || !StockReservation.safeReference(assurance)
                    || !StockReservation.safeReference(decision) || approvalRequirement == null) return false;
            return switch (approvalRequirement) {
                case UNRESOLVED -> false;
                case NOT_REQUIRED -> approval == null;
                case REQUIRED -> approval != null && approval.principal() != null && !actor.equals(approval.principal())
                        && approval.eligible() && approval.currentness() == Currentness.CURRENT
                        && StockReservation.safeReference(approval.reference()) && decision.equals(approval.decision());
            };
        }
    }

    /** Current contextual authority for this exact recovery request. */
    Grant authorize(Request request);
}
