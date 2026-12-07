package com.enterprise.fashion.ecommerce.pricing.application.query;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePricePersistencePort;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Pricing-owned phase B/D observation. Deliberately composed only in authorized runtimes. */
public final class ObserveSearchBasePrices implements SearchBasePriceEvidence {
    private final BasePricePersistencePort persistence;
    private final TransactionTemplate reads;

    public ObserveSearchBasePrices(BasePricePersistencePort persistence, PlatformTransactionManager manager) {
        this.persistence = Objects.requireNonNull(persistence);
        reads = new TransactionTemplate(manager);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public Result observe(List<Subject> requested, long deadlineNanos) {
        if (requested == null || requested.size() > MAX_SUBJECTS) return new InvalidRequest();
        var subjects = new ArrayList<Subject>(requested.size());
        var variants = new HashSet<String>();
        for (Subject subject : requested) {
            if (subjects.size() == MAX_SUBJECTS || subject == null || !variants.add(subject.variantReference())) {
                return new InvalidRequest();
            }
            subjects.add(subject);
        }
        if (TransactionSynchronizationManager.isActualTransactionActive() || expired(deadlineNanos)) {
            return new Unavailable();
        }
        if (subjects.isEmpty()) return new Batch(List.of(), new Accounting(0, 0, 0, 0));
        try {
            Result result = reads.execute(status -> {
                if (!status.isNewTransaction() || expired(deadlineNanos)) return new Unavailable();
                return completeBatch(subjects, persistence.readSearchHeads(List.copyOf(subjects), deadlineNanos));
            });
            return result == null || expired(deadlineNanos) ? new Unavailable() : result;
        } catch (CannotCreateTransactionException unavailable) {
            return new Unavailable();
        } catch (TransactionException | DataAccessResourceFailureException uncertainCleanup) {
            return new CleanupUnconfirmed();
        } catch (DataAccessException | IllegalStateException invalidEvidence) {
            return new Unavailable();
        }
    }

    private static boolean expired(long deadline) {
        return deadline - System.nanoTime() <= 0 || Thread.currentThread().isInterrupted();
    }

    private static Result completeBatch(List<Subject> subjects, List<BasePricePersistencePort.SearchHeadRow> rows) {
        if (rows.size() != subjects.size()) return new Unavailable();
        var entries = new ArrayList<Entry>(rows.size());
        int matched = 0;
        int bytes = 0;
        for (int index = 0; index < rows.size(); index++) {
            var row = rows.get(index);
            if (row.ordinal() != index + 1 || row.matchedRows() < 0 || row.matchedRows() > 3
                    || row.outcome() == null) return new Unavailable();
            var entry = new Entry(subjects.get(index), row.outcome());
            int framed = entry.logicalProjectionBytes();
            if (framed > MAX_RESULT_BYTES) return new Unavailable();
            matched += row.matchedRows();
            bytes += framed;
            entries.add(entry);
        }
        return new Batch(entries, new Accounting(subjects.size(), rows.size(), matched, bytes));
    }
}
