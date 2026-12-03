package com.enterprise.fashion.ecommerce.cart.application;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

/** Cart intent only. A trusted composition supplies the authorized owner and explicit fixture bounds. */
public final class ControlledCart {
    public record Owner(UUID id) {
        public Owner { Objects.requireNonNull(id); }
    }
    public record Subject(String productId, String variantId) {
        public Subject {
            if (!valid(productId) || !valid(variantId)) throw new IllegalArgumentException("Invalid Cart subject");
        }
        private static boolean valid(String value) {
            return value != null && value.matches("[A-Za-z0-9_-]{1,128}");
        }
    }
    public enum Action { ADD, REPLACE, REMOVE }
    public enum Eligibility { ELIGIBLE, INELIGIBLE, UNAVAILABLE }
    public enum Outcome { COMMITTED, ABSENT, CONFLICT, INELIGIBLE, UNAVAILABLE, UNRESOLVED }
    public record Intent(UUID operationId, long revision, Action action, Subject subject, int quantity) {
        public Intent {
            Objects.requireNonNull(operationId);
            Objects.requireNonNull(action);
            Objects.requireNonNull(subject);
            if (revision < 0 || revision >= 9_007_199_254_740_991L || quantity < 0
                    || (quantity == 0) != (action == Action.REMOVE)) {
                throw new IllegalArgumentException("Invalid Cart intent");
            }
        }
    }
    public record Item(Subject subject, int quantity) {}
    public record Snapshot(UUID cartId, long revision, List<Item> items) {
        public Snapshot { items = List.copyOf(items); }
    }
    public interface Store {
        Snapshot provision(Owner owner);
        Snapshot read(Owner owner);
        Outcome observe(Owner owner, Intent intent);
        Outcome apply(Owner owner, Intent intent, int itemLimit);
    }

    private final Store store;
    private final Function<Subject, Eligibility> eligibility;
    private final int quantityLimit;
    private final int itemLimit;

    public ControlledCart(Store store, Function<Subject, Eligibility> eligibility, int quantityLimit, int itemLimit) {
        this.store = Objects.requireNonNull(store);
        this.eligibility = Objects.requireNonNull(eligibility);
        if (quantityLimit < 1 || itemLimit < 1) throw new IllegalArgumentException("Explicit Cart bounds required");
        this.quantityLimit = quantityLimit;
        this.itemLimit = itemLimit;
    }

    public Snapshot provision(Owner owner) { return store.provision(Objects.requireNonNull(owner)); }
    public Snapshot read(Owner owner) { return store.read(Objects.requireNonNull(owner)); }

    public Outcome reconcile(Owner owner, Intent intent) {
        try {
            return store.observe(Objects.requireNonNull(owner), Objects.requireNonNull(intent));
        } catch (DataAccessException | TransactionException failure) {
            return Outcome.UNAVAILABLE;
        }
    }

    public Outcome mutate(Owner owner, Intent intent) {
        Outcome prior = reconcile(owner, intent);
        if (prior != Outcome.ABSENT) return prior;
        if (intent.quantity() > quantityLimit) return Outcome.CONFLICT;
        if (intent.action() != Action.REMOVE) {
            switch (eligibility.apply(intent.subject())) {
                case INELIGIBLE -> { return Outcome.INELIGIBLE; }
                case UNAVAILABLE -> { return Outcome.UNAVAILABLE; }
                case ELIGIBLE -> { }
            }
        }
        try {
            return store.apply(owner, intent, itemLimit);
        } catch (DataAccessException | TransactionException failure) {
            return Outcome.UNRESOLVED;
        }
    }
}
