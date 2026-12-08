package com.enterprise.fashion.ecommerce.product.adapter.out.persistence;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductLifecycle;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductRevision;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Exact Product-owned observation, composed only with a purpose-specific trusted authority. */
public final class ObserveClassificationProductReference {

    public enum Purpose { CATEGORY_CLASSIFICATION }
    public record Request(String caller, Purpose purpose, ProductId product) {}
    public record Grant(String caller, Purpose purpose, ProductId product) {}
    public interface Authority {
        Grant authorize(Request request);
    }

    public static final class CleanupUnconfirmed extends RuntimeException {}

    public sealed interface Outcome permits Reference, Failure {}
    public record Reference(ProductId id, ProductLifecycle lifecycle, ProductRevision revision) implements Outcome {}
    public enum Failure implements Outcome { INVALID_INPUT, DENIED, NOT_FOUND, UNAVAILABLE }

    private final Authority authority;
    private final TransactionOperations reads;
    private final JdbcClient jdbc;

    public ObserveClassificationProductReference(Authority authority, TransactionOperations reads, JdbcClient jdbc) {
        this.authority = Objects.requireNonNull(authority);
        this.reads = Objects.requireNonNull(reads);
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    public Outcome observe(Request request, long workDeadline) {
        if (request == null || request.product() == null) return Failure.INVALID_INPUT;
        if (request.caller() == null || request.caller().isBlank()
                || request.purpose() != Purpose.CATEGORY_CLASSIFICATION) return Failure.DENIED;
        if (TransactionSynchronizationManager.isActualTransactionActive()) return Failure.UNAVAILABLE;
        var completion = new ReadCompletion();
        try {
            var expected = new Grant(request.caller(), request.purpose(), request.product());
            if (!expected.equals(authority.authorize(request))) return Failure.DENIED;
            if (remaining(workDeadline) < 1) return Failure.UNAVAILABLE;
            Outcome result = reads.execute(status -> {
                if (!status.isNewTransaction() || !TransactionSynchronizationManager.isActualTransactionActive()
                        || !TransactionSynchronizationManager.isSynchronizationActive()) {
                    throw new IllegalStateException("Product evidence requires an owner transaction");
                }
                TransactionSynchronizationManager.registerSynchronization(completion);
                completion.entered = true;
                long remaining = remaining(workDeadline);
                if (remaining < 2) return Failure.UNAVAILABLE;
                jdbc.sql("""
                        SELECT set_config('transaction_timeout', :remaining, true),
                               set_config('statement_timeout', :remaining, true),
                               set_config('lock_timeout', :lock, true)
                        """).param("remaining", remaining + "ms")
                        .param("lock", Math.min(225, remaining / 2) + "ms")
                        .query((row, index) -> row.getString(1)).single();
                if (remaining(workDeadline) < 1) return Failure.UNAVAILABLE;
                return jdbc.sql("""
                        SELECT product_id, lifecycle, representation_revision FROM product.product
                        WHERE product_id = :id
                        """).param("id", request.product().value())
                        .query((row, index) -> {
                            var id = new ProductId(row.getString(1));
                            if (!request.product().equals(id)) throw new IllegalStateException("Product evidence mismatch");
                            return (Outcome) new Reference(id, ProductLifecycle.valueOf(row.getString(2)),
                                    new ProductRevision(row.getString(3)));
                        }).optional().orElse(Failure.NOT_FOUND);
            });
            return result != null && completion.status == TransactionSynchronization.STATUS_COMMITTED
                    && remaining(workDeadline) > 0 ? result : Failure.UNAVAILABLE;
        } catch (RuntimeException failure) {
            return Failure.UNAVAILABLE;
        } finally {
            if (completion.entered && completion.status == TransactionSynchronization.STATUS_UNKNOWN) {
                throw new CleanupUnconfirmed();
            }
        }
    }

    private static final class ReadCompletion implements TransactionSynchronization {
        private boolean entered;
        private int status = STATUS_UNKNOWN;

        @Override
        public void afterCompletion(int state) {
            status = state;
        }
    }

    private static long remaining(long deadline) {
        return Thread.currentThread().isInterrupted() ? 0 : TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
    }
}
