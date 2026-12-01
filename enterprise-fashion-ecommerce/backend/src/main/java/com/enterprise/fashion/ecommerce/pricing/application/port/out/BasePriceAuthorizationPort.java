package com.enterprise.fashion.ecommerce.pricing.application.port.out;

import java.util.Objects;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.pricing.domain.model.Money;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;

/** Controlled authority input. No live authority implementation is registered. */
@FunctionalInterface
public interface BasePriceAuthorizationPort {
    enum Action { INITIALIZE, REPLACE, WITHDRAW }

    record Intent(UUID operation, Subject subject, Action action, String expectedRevision, Money money,
            String correlation) {
        public Intent {
            Objects.requireNonNull(operation);
            Objects.requireNonNull(subject);
            Objects.requireNonNull(action);
            if ((action == Action.INITIALIZE) != (expectedRevision == null)
                    || (expectedRevision != null && (expectedRevision.isBlank()
                    || expectedRevision.equals(operation.toString())))
                    || (action == Action.WITHDRAW) != (money == null)
                    || correlation == null || !correlation.matches("[A-Za-z0-9._-]{1,128}")) {
                throw new IllegalArgumentException("Invalid base-price intent");
            }
            if (money != null) {
                new VariantBasePriceAssignment(subject, operation.toString(), money,
                        VariantBasePriceAssignment.State.CURRENT);
            }
        }

        public String revision() { return operation.toString(); }
    }

    sealed interface Decision permits Authorized, Denied, Unavailable, Invalid {}
    enum Currentness { CURRENT, STALE, REVOKED, UNKNOWN }
    enum ApprovalRequirement { REQUIRED, NOT_REQUIRED, UNRESOLVED }

    /** The trusted owner attests assignment and assurance for this exact decision. */
    record ActorEvidence(UUID principal, Currentness currentness, String assignmentReference,
            String assuranceReference) {}

    /** Eligibility, currentness and decision binding must all be attested by the trusted owner. */
    record ApprovalEvidence(UUID principal, boolean eligible, Currentness currentness,
            String approvalReference, String decisionReference) {}

    record Authorized(Intent intent, ConfirmedAssociation association, ActorEvidence actor,
            String decisionReference, ApprovalRequirement approvalRequirement, ApprovalEvidence approval)
            implements Decision {
        public boolean validContext() {
            if (actor == null || actor.principal() == null || actor.currentness() != Currentness.CURRENT
                    || !reference(actor.assignmentReference()) || !reference(actor.assuranceReference())
                    || !reference(decisionReference) || approvalRequirement == null) return false;
            return switch (approvalRequirement) {
                case NOT_REQUIRED -> approval == null;
                case UNRESOLVED -> false;
                case REQUIRED -> approval != null && approval.principal() != null
                        && !actor.principal().equals(approval.principal()) && approval.eligible()
                        && approval.currentness() == Currentness.CURRENT
                        && reference(approval.approvalReference())
                        && decisionReference.equals(approval.decisionReference());
            };
        }

        private static boolean reference(String value) {
            return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
        }
    }
    record Denied() implements Decision {}
    record Unavailable() implements Decision {}
    record Invalid() implements Decision {}

    Decision authorize(Intent intent, ConfirmedAssociation association);
}
