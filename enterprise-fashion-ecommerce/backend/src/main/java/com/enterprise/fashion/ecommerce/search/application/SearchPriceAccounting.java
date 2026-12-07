package com.enterprise.fashion.ecommerce.search.application;

import java.util.List;

import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence.*;

/** One request, with exactly the same ordered subject set for both Pricing observations. */
final class SearchPriceAccounting {
    private final List<Reference> subjects;
    private int batches;
    private long observed;
    private long returned;
    private long matched;
    private long projected;

    SearchPriceAccounting(List<Reference> subjects) { this.subjects = List.copyOf(subjects); }

    boolean reserve() {
        return subjects.size() <= SearchBasePriceEvidence.MAX_SUBJECTS
                && ++batches <= SearchBasePriceEvidence.MAX_BATCHES
                && (long) batches * subjects.size() <= SearchBasePriceEvidence.MAX_OBSERVATIONS;
    }

    boolean accept(Batch batch) {
        var counts = batch.accounting();
        if (counts == null || batch.entries().size() != subjects.size()
                || counts.subjectObservations() != subjects.size() || counts.resultRows() != subjects.size()) return false;
        long bytes = 0;
        int minimumRows = 0;
        int maximumRows = 0;
        for (int index = 0; index < subjects.size(); index++) {
            Entry entry = batch.entries().get(index);
            if (entry == null || !entry.refersTo(subjects.get(index)) || entry.outcome() == null) return false;
            switch (entry.outcome()) {
                case Current current -> {
                    if (!validCurrent(current)) return false;
                    minimumRows += 3;
                    maximumRows += 3;
                }
                case Withdrawn withdrawn -> {
                    if (!validHead(withdrawn.head()) || withdrawn.head().action() != Action.WITHDRAW) return false;
                    minimumRows += 3;
                    maximumRows += 3;
                }
                case Missing ignored -> { }
                case Unresolved ignored -> {
                    minimumRows += 1;
                    maximumRows += 3;
                }
            }
            int length = entry.logicalProjectionBytes();
            if (length <= 0 || length > SearchBasePriceEvidence.MAX_RESULT_BYTES) return false;
            bytes += length;
        }
        if (counts.matchedRows() < minimumRows || counts.matchedRows() > maximumRows
                || counts.projectedBytes() != bytes) return false;
        observed += counts.subjectObservations();
        returned += counts.resultRows();
        matched += counts.matchedRows();
        projected += counts.projectedBytes();
        return observed <= SearchBasePriceEvidence.MAX_OBSERVATIONS
                && returned <= SearchBasePriceEvidence.MAX_OBSERVATIONS
                && matched <= SearchBasePriceEvidence.MAX_MATCHED_ROWS
                && projected <= (long) SearchBasePriceEvidence.MAX_OBSERVATIONS * SearchBasePriceEvidence.MAX_RESULT_BYTES;
    }

    private static boolean validCurrent(Current current) {
        if (!validHead(current.head()) || current.head().action() == Action.WITHDRAW
                || !"ZAR".equals(current.currencyCode())) return false;
        var amount = current.amount();
        return amount.signum() > 0 && amount.scale() >= 0 && amount.scale() <= 30
                && (long) amount.precision() - amount.scale() <= 30;
    }

    private static boolean validHead(Head head) {
        return head != null && head.operationId() != null && head.action() != null;
    }
}
