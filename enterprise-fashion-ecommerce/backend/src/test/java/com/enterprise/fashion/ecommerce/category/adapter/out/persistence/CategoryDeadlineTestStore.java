package com.enterprise.fashion.ecommerce.category.adapter.out.persistence;

import java.util.function.LongSupplier;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Connects the owner store to a test clock while retaining the real JDBC execution path. */
public final class CategoryDeadlineTestStore {
    private CategoryDeadlineTestStore() {}

    public static PostgresCategoryLifecycleStore withClock(JdbcClient jdbc, JdbcTemplate statements,
                                                            LongSupplier clock) {
        return new PostgresCategoryLifecycleStore(jdbc, statements, clock);
    }
}
