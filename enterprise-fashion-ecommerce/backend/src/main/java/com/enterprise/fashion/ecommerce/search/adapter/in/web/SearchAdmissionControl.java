package com.enterprise.fashion.ecommerce.search.adapter.in.web;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import com.enterprise.fashion.ecommerce.search.application.SearchableProductSource;

/** Admission follows worker and database cleanup, rather than response completion. */
final class SearchAdmissionControl {
    enum Rejection { BUSY, DEADLINE, ERROR }

    private final Semaphore permits = new Semaphore(2);

    <T> T execute(long deadline, Supplier<T> work, java.util.function.Function<Rejection, T> reject) {
        if (!permits.tryAcquire()) return reject.apply(Rejection.BUSY);
        if (deadline - System.nanoTime() <= 0) {
            permits.release();
            return reject.apply(Rejection.DEADLINE);
        }
        var response = new CompletableFuture<T>();
        Thread worker = Thread.ofVirtual().unstarted(() -> {
            boolean cleanupConfirmed = true;
            try {
                response.complete(work.get());
            } catch (SearchableProductSource.CleanupUnconfirmed uncertain) {
                // No evidence proves termination. Keep this slot unavailable for the runtime's lifetime.
                cleanupConfirmed = false;
                response.complete(reject.apply(Rejection.DEADLINE));
            } catch (RuntimeException failed) {
                response.completeExceptionally(failed);
            } finally {
                if (cleanupConfirmed) permits.release();
            }
        });
        try {
            worker.start();
        } catch (RuntimeException failed) {
            permits.release();
            return reject.apply(Rejection.ERROR);
        }
        try {
            return response.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException expired) {
            worker.interrupt();
            return reject.apply(Rejection.DEADLINE);
        } catch (InterruptedException cancelled) {
            worker.interrupt();
            Thread.currentThread().interrupt();
            return reject.apply(Rejection.DEADLINE);
        } catch (ExecutionException failed) {
            return reject.apply(Rejection.ERROR);
        }
    }
}
