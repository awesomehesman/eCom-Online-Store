package com.enterprise.fashion.ecommerce.pricing.application.api;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.pricing.domain.model.Money;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;

/** Controlled, exact-subject Pricing evidence. The consumer owns admission and cumulative request accounting. */
@FunctionalInterface
public interface SearchBasePriceEvidence {
    int MAX_SUBJECTS = 2_100;
    int MAX_BATCHES = 2;
    int MAX_OBSERVATIONS = MAX_SUBJECTS * MAX_BATCHES;
    int MAX_MATCHED_ROWS = MAX_OBSERVATIONS * 3;
    int MAX_RESULT_BYTES = 1_024;

    Result observe(List<Subject> subjects, long deadlineNanos);

    record Reference(String productReference, String variantReference) {
        @Override public String toString() { return "SearchPriceReference[redacted]"; }
    }

    default Result observeReferences(List<Reference> references, long deadlineNanos) {
        if (references == null || references.size() > MAX_SUBJECTS) return new InvalidRequest();
        var subjects = new java.util.ArrayList<Subject>(references.size());
        for (Reference reference : references) {
            if (reference == null || subjects.size() == MAX_SUBJECTS) return new InvalidRequest();
            try {
                subjects.add(new Subject(reference.productReference(), reference.variantReference()));
            } catch (IllegalArgumentException invalid) {
                return new InvalidRequest();
            }
        }
        return observe(List.copyOf(subjects), deadlineNanos);
    }

    sealed interface Result permits Batch, InvalidRequest, Unavailable, CleanupUnconfirmed { }

    record Batch(List<Entry> entries, Accounting accounting) implements Result {
        public Batch { entries = List.copyOf(entries); }
        public boolean resolved() { return entries.stream().noneMatch(entry -> entry.outcome() instanceof Unresolved); }
        @Override public String toString() { return "SearchPriceBatch[redacted]"; }
    }

    /** A missing subject still counts as one input observation and one result row. */
    record Accounting(int subjectObservations, int resultRows, int matchedRows, int projectedBytes) { }
    record InvalidRequest() implements Result { }
    record Unavailable() implements Result { }
    record CleanupUnconfirmed() implements Result { }

    record Entry(Subject subject, Outcome outcome) {
        public boolean refersTo(Reference reference) {
            return subject != null && subject.productReference().equals(reference.productReference())
                    && subject.variantReference().equals(reference.variantReference());
        }

        public int logicalProjectionBytes() {
            int framed = 3 * Integer.BYTES + subject.productReference().length()
                    + subject.variantReference().length() + 1;
            if (outcome instanceof Current current) {
                framed += 4 * Integer.BYTES + 36 + current.head().action().name().length()
                        + current.money().currency().code().length() + current.money().amount().toPlainString().length();
            } else if (outcome instanceof Withdrawn withdrawn) {
                framed += 2 * Integer.BYTES + 36 + withdrawn.head().action().name().length();
            }
            return framed;
        }

        @Override public String toString() { return "SearchPriceEntry[redacted]"; }
    }

    sealed interface Outcome permits Current, Missing, Withdrawn, Unresolved { }
    enum Action { INITIALIZE, REPLACE, WITHDRAW }
    /** V21 binds the revision text to the same operation UUID. */
    record Head(UUID operationId, Action action) {
        @Override public String toString() { return "SearchPriceHead[redacted]"; }
    }
    record Current(Money money, Head head) implements Outcome {
        public BigDecimal amount() { return money == null ? null : money.amount(); }
        public String currencyCode() { return money == null ? null : money.currency().code(); }

        @Override public String toString() { return "CurrentSearchPrice[redacted]"; }
    }
    record Missing() implements Outcome { }
    record Withdrawn(Head head) implements Outcome { }
    record Unresolved() implements Outcome { }
}
