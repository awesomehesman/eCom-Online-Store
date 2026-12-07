package com.enterprise.fashion.ecommerce.product.adapter.out.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import com.enterprise.fashion.ecommerce.product.application.usecase.ProductPublicationOperations;
import com.enterprise.fashion.ecommerce.product.application.usecase.ProductPublicationOperations.PriceSearchObservation;
import com.enterprise.fashion.ecommerce.product.application.usecase.ReadSearchableProducts;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import org.springframework.jdbc.core.simple.JdbcClient;

/** PostgreSQL 18 transaction-local bounds for the Product-owned search read. */
public final class PostgresSearchableProductRead implements ReadSearchableProducts.PriceCoverage {
    private final ProductPublicationOperations publication;
    private final JdbcClient jdbc;

    public PostgresSearchableProductRead(ProductPublicationOperations publication, JdbcClient jdbc) {
        this.publication = publication;
        this.jdbc = jdbc;
    }

    @Override
    public Optional<List<ProductDescription>> read(long deadlineNanos, boolean includeVariants) {
        return publication.readSearchableProducts(() -> configureBudget(deadlineNanos),
                () -> withinBudget(deadlineNanos), this::descriptionsFit, includeVariants);
    }

    @Override
    public Optional<PriceSearchObservation> observePriceSearch(UUID request, long deadlineNanos) {
        return publication.observePriceSearch(request, deadlineNanos, () -> configureBudget(deadlineNanos),
                () -> withinBudget(deadlineNanos), this::descriptionsFit);
    }

    @Override
    public boolean verifyPriceSearch(PriceSearchObservation observation, UUID request, long deadlineNanos) {
        return publication.verifyPriceSearch(observation, request, deadlineNanos, () -> configureBudget(deadlineNanos),
                () -> withinBudget(deadlineNanos));
    }

    private static boolean withinBudget(long deadlineNanos) {
        return deadlineNanos - System.nanoTime() > 0 && !Thread.currentThread().isInterrupted();
    }

    private boolean configureBudget(long deadlineNanos) {
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
        if (remaining <= 0 || Thread.currentThread().isInterrupted()) {
            return false;
        }
        String lifetime = remaining + "ms";
        // Leave time for rollback before PostgreSQL's final transaction deadline.
        String statement = Math.max(1, remaining - Math.max(1, remaining / 10)) + "ms";
        String lock = Math.max(1, remaining / 2) + "ms";
        jdbc.sql("""
                SELECT set_config('transaction_timeout', :lifetime, true),
                       set_config('statement_timeout', :budget, true),
                       set_config('lock_timeout', :lock, true)
                """).param("lifetime", lifetime).param("budget", statement).param("lock", lock)
                .query((row, index) -> row.getString(1)).single();
        return true;
    }

    private boolean descriptionsFit(List<ProductId> candidates) {
        if (candidates.isEmpty()) return true;
        // Measure within the same snapshot, before transferring or reconstructing Product content.
        return !jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM product.product WHERE product_id IN (:ids)
                  AND char_length(content_name)::bigint + char_length(content_description) > 10000)
                """).param("ids", candidates.stream().map(ProductId::value).toList())
                .query(Boolean.class).single();
    }
}
