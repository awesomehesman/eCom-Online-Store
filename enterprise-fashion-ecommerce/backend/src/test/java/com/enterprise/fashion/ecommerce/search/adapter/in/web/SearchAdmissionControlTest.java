package com.enterprise.fashion.ecommerce.search.adapter.in.web;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SearchAdmissionControlTest {
    @Test
    void unconfirmedDatabaseCleanupKeepsCapacityUnavailable() {
        var admission = new SearchAdmissionControl();
        for (int index = 0; index < 2; index++) {
            assertThat(admission.<String>execute(System.nanoTime() + TimeUnit.SECONDS.toNanos(5), () -> {
                throw new com.enterprise.fashion.ecommerce.search.application.SearchableProductSource.CleanupUnconfirmed();
            }, Enum::name)).isEqualTo("DEADLINE");
        }
        assertThat(admission.execute(System.nanoTime() + TimeUnit.SECONDS.toNanos(5),
                () -> "unexpected worker", Enum::name)).isEqualTo("BUSY");
    }

    @Test
    void deadlinesDoNotReleasePermitsWhenWorkersHaveNotCleanedUp() throws Exception {
        var admission = new SearchAdmissionControl();
        var started = new CountDownLatch(2);
        var cancelled = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        try (var requests = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<String> request = () -> admission.execute(
                    System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250), () -> {
                        started.countDown();
                        try {
                            release.await();
                        } catch (InterruptedException requested) {
                            cancelled.countDown();
                            try {
                                release.await();
                            } catch (InterruptedException unexpected) {
                                Thread.currentThread().interrupt();
                            }
                        }
                        return "finished";
                    }, Enum::name);
            var first = requests.submit(request);
            var second = requests.submit(request);
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("DEADLINE");
                assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo("DEADLINE");
                assertThat(cancelled.await(5, TimeUnit.SECONDS)).isTrue();
                for (int index = 0; index < 3; index++) {
                    assertThat(admission.execute(System.nanoTime() + TimeUnit.SECONDS.toNanos(5),
                            () -> "unexpected worker", Enum::name)).isEqualTo("BUSY");
                }
            } finally {
                release.countDown();
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            String result;
            do {
                result = admission.execute(deadline, () -> "admitted", Enum::name);
                Thread.yield();
            } while ("BUSY".equals(result) && System.nanoTime() < deadline);
            assertThat(result).isEqualTo("admitted");
        }
    }
}
