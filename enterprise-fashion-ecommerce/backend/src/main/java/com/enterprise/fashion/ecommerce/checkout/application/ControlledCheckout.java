package com.enterprise.fashion.ecommerce.checkout.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Controlled orchestration. Ports enter their own transactions and never expose owning persistence. */
public final class ControlledCheckout {
    public enum Status { INITIATED, ACKNOWLEDGEMENT_REQUIRED, RESERVING, READY, RECOVERY_REQUIRED, CANCELLED, INVALIDATED }
    public enum Reason { CUSTOMER_CANCELLED, CART_CHANGED, PRICE_CHANGED, PRODUCT_INELIGIBLE, PRODUCT_CHANGED,
        RESERVATION_ENDED, EVIDENCE_UNAVAILABLE, ALLOCATION_FAILED }
    public record CommercialObservation(Commercial evidence, Reason failure) {
        public CommercialObservation {
            if ((evidence == null) == (failure == null)) throw new IllegalArgumentException("Expected evidence or failure");
        }
    }
    private record Current(List<Line> lines, Reason failure) {}
    public enum HoldState { ACTIVE, COMMITTED, ABSENT, EXPIRED, RELEASED, FAILED, UNKNOWN }
    public enum Stage { NEW, PLANNED, HELD, RELEASING, CLEARED }
    public record Context(UUID owner, UUID cart) {
        public Context { Objects.requireNonNull(owner); Objects.requireNonNull(cart); }
    }
    public record Item(String product, String variant, int quantity) {
        public Item {
            if (product == null || variant == null || quantity < 1
                    || !product.matches("[A-Za-z0-9_-]{1,128}") || !variant.matches("[A-Za-z0-9_-]{1,128}")) {
                throw new IllegalArgumentException("Invalid Checkout line");
            }
        }
    }
    public record Cart(long revision, List<Item> items) {
        public Cart { items = List.copyOf(items); }
    }
    public record Commercial(String productEvidence, String priceEvidence, BigDecimal amount) {
        public Commercial {
            Objects.requireNonNull(productEvidence);
            Objects.requireNonNull(priceEvidence);
            if (amount == null || amount.signum() <= 0) throw new IllegalArgumentException("Current ZAR price required");
        }
    }
    public record Hold(HoldState state, Instant expiresAt) {}
    public record Line(UUID id, Item item, UUID reservation, UUID reserveOperation, UUID releaseOperation,
            Stage stage, Commercial commercial) {
        Line with(Stage next) {
            return new Line(id, item, reservation, reserveOperation, releaseOperation, next, commercial);
        }
        Line with(Commercial current) {
            return new Line(id, item, reservation, reserveOperation, releaseOperation, stage, current);
        }
        static Line create(Item item) {
            return new Line(UUID.randomUUID(), item, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                    Stage.NEW, null);
        }
    }
    public record Attempt(UUID id, Context context, UUID initiation, long cartRevision, long revision,
            Status status, UUID quote, Reason reason, List<Line> lines) {
        public Attempt { lines = List.copyOf(lines); }
        public boolean terminal() { return status == Status.CANCELLED || status == Status.INVALIDATED; }
        Attempt update(Status next, UUID evidence, Reason cause, List<Line> updated) {
            return new Attempt(id, context, initiation, cartRevision, Math.incrementExact(revision),
                    next, evidence, cause, updated);
        }
    }
    public record FinalTerms(String policy, String currency, BigDecimal payable, String evidence) {
        public FinalTerms {
            if (!"CONTROLLED-COMMERCIAL-V1".equals(policy) || !"ZAR".equals(currency)
                    || payable == null || payable.scale() != 2 || payable.signum() <= 0
                    || evidence == null || evidence.isBlank() || evidence.length() > 65536) {
                throw new IllegalArgumentException("Invalid final commercial evidence");
            }
        }
    }

    public record PurchaseIntent(Context context, UUID checkout, long revision, UUID operation, FinalTerms acknowledged) {
        public PurchaseIntent {
            Objects.requireNonNull(context);
            Objects.requireNonNull(checkout);
            Objects.requireNonNull(operation);
            Objects.requireNonNull(acknowledged);
            if (revision < 0) throw new IllegalArgumentException("Invalid Checkout revision");
        }
    }

    public record PurchaseClaim(PurchaseIntent intent, Attempt snapshot, UUID paymentOperation, UUID orderOperation,
            List<UUID> commitmentOperations) {
        public PurchaseClaim { commitmentOperations = List.copyOf(commitmentOperations); }
    }

    public static final class PurchaseDispatchAuthorization {
        private final PurchaseClaim claim;
        private boolean used;

        private PurchaseDispatchAuthorization(PurchaseClaim claim) {
            this.claim = claim;
        }

        synchronized boolean consume(PurchaseClaim exact) {
            if (used || !claim.equals(exact)) return false;
            used = true;
            return true;
        }
    }

    @FunctionalInterface
    public interface PurchaseAuthority {
        boolean permits(PurchaseIntent intent);
    }

    @FunctionalInterface
    public interface FinalCommercial {
        FinalTerms observe(Attempt attempt);
    }

    public interface Store {
        Optional<Attempt> initiated(Context scope, UUID operation);
        Optional<Attempt> active(Context scope);
        Optional<Attempt> find(Context scope, UUID id);
        boolean insert(Attempt attempt);
        boolean update(Attempt attempt);
        Optional<PurchaseClaim> claim(Context context, UUID checkout);
        boolean insertClaim(PurchaseClaim claim);
        boolean startDispatch(PurchaseClaim claim);
        boolean dispatchStarted(PurchaseClaim claim);
    }
    public interface Observations {
        Optional<Cart> cart(Context scope);
        CommercialObservation commercial(Item item);
    }
    public interface Inventory {
        Hold reserve(Attempt attempt, Line line);
        Hold observe(Attempt attempt, Line line);
        Hold reconcileReserve(Attempt attempt, Line line);
        Hold release(Attempt attempt, Line line);
        Hold reconcileRelease(Attempt attempt, Line line);
    }

    private final Store store;
    private final Observations observations;
    private final Inventory inventory;

    public ControlledCheckout(Store store, Observations observations, Inventory inventory) {
        this.store = Objects.requireNonNull(store);
        this.observations = Objects.requireNonNull(observations);
        this.inventory = Objects.requireNonNull(inventory);
    }

    // The isolated runtime has a single coordinator. Durable revision checks remain
    // authoritative for local writes; no database transaction spans another owner's call.
    public synchronized PurchaseClaim claim(PurchaseIntent intent, PurchaseAuthority authority, FinalCommercial pricing) {
        if (!authority.permits(intent)) throw new Absent();
        var existing = store.claim(intent.context(), intent.checkout());
        if (existing.isPresent()) {
            if (!existing.get().intent().equals(intent)) throw new Conflict();
            return existing.get();
        }
        Attempt snapshot = inspect(intent.context(), intent.checkout());
        requireCurrentPurchaseEvidence(intent, snapshot, pricing);
        var claim = new PurchaseClaim(intent, snapshot, UUID.randomUUID(), UUID.randomUUID(),
                snapshot.lines().stream().map(line -> UUID.randomUUID()).toList());
        if (!store.insertClaim(claim)) throw new Conflict();
        return claim;
    }

    public Optional<PurchaseClaim> observePurchase(Context scope, UUID checkout, UUID originalOperation) {
        return store.claim(scope, checkout).filter(claim -> claim.intent().operation().equals(originalOperation));
    }

    public Optional<PurchaseDispatchAuthorization> authorizePurchaseDispatch(PurchaseClaim claim,
            PurchaseAuthority authority, FinalCommercial pricing) {
        return beginPurchaseDispatch(claim, authority, pricing)
                ? Optional.of(new PurchaseDispatchAuthorization(claim)) : Optional.empty();
    }

    /** True only for the first authorized dispatch. A replay must observe its original Payment operation. */
    public synchronized boolean beginPurchaseDispatch(PurchaseClaim claim, PurchaseAuthority authority,
            FinalCommercial pricing) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Checkout dispatch requires an owner-local commit");
        }
        var intent = claim.intent();
        if (!authority.permits(intent)) throw new Absent();
        var exact = store.claim(intent.context(), intent.checkout()).filter(claim::equals).orElseThrow(Conflict::new);
        if (store.dispatchStarted(exact)) return false;
        var current = store.find(intent.context(), intent.checkout()).filter(exact.snapshot()::equals)
                .orElseThrow(Conflict::new);
        requireCurrentPurchaseEvidence(intent, current, pricing);
        return store.startDispatch(exact);
    }

    private void requireCurrentPurchaseEvidence(PurchaseIntent intent, Attempt attempt, FinalCommercial pricing) {
        if (attempt.status() != Status.READY || attempt.revision() != intent.revision()) throw new Conflict();
        var rechecked = current(attempt);
        if (rechecked.failure() != null || !attempt.lines().equals(rechecked.lines())
                || !intent.acknowledged().equals(pricing.observe(attempt))) throw new Conflict();
        for (Line line : attempt.lines()) {
            if (inventory.observe(attempt, line).state() != HoldState.ACTIVE) throw new Conflict();
        }
    }

    public synchronized Attempt initiate(Context scope, UUID operation, long expectedCartRevision) {
        Objects.requireNonNull(operation);
        var repeated = store.initiated(scope, operation);
        if (repeated.isPresent()) {
            Attempt previous = repeated.get();
            if (previous.cartRevision() != expectedCartRevision) throw new Conflict();
            return previous;
        }
        if (store.active(scope).isPresent()) throw new Conflict();
        var original = observations.cart(scope).filter(cart -> cart.revision() == expectedCartRevision
                && !cart.items().isEmpty()).orElseThrow(Conflict::new);
        var lines = original.items().stream().sorted(java.util.Comparator.comparing(Item::product)
                .thenComparing(Item::variant)).map(Line::create).toList();
        var attempt = new Attempt(UUID.randomUUID(), scope, operation, expectedCartRevision, 0,
                Status.INITIATED, null, null, lines);
        if (!store.insert(attempt)) throw new Conflict();
        return attempt;
    }

    public synchronized Optional<Attempt> active(Context scope) {
        return store.active(scope).map(attempt -> inspect(scope, attempt.id()));
    }

    public synchronized Attempt inspect(Context scope, UUID id, UUID initiation) {
        requireInitiation(scope, id, initiation);
        return inspect(scope, id);
    }

    public void requireInitiation(Context scope, UUID id, UUID initiation) {
        store.find(scope, id).filter(saved -> saved.initiation().equals(initiation)).orElseThrow(Absent::new);
    }

    public synchronized Attempt inspect(Context scope, UUID id) {
        Attempt attempt = store.find(scope, id).orElseThrow(Absent::new);
        if (store.claim(scope, id).isPresent()) throw new Conflict();
        if (attempt.terminal()) return attempt;
        if (attempt.status() == Status.RECOVERY_REQUIRED) return cleanup(attempt);
        var observed = current(attempt);
        if (observed.failure() != null) return invalidate(attempt, observed.failure());
        List<Line> lines = observed.lines();
        if (attempt.status() == Status.READY || attempt.status() == Status.RESERVING) {
            if (!lines.equals(attempt.lines())) return invalidate(attempt, changedEvidence(attempt.lines(), lines));
            if (attempt.status() == Status.RESERVING) return reserve(attempt);
            for (Line line : attempt.lines()) {
                HoldState state = inventory.observe(attempt, line).state();
                if (state != HoldState.ACTIVE) return invalidate(attempt, holdFailure(state));
            }
            return attempt;
        }
        if (attempt.status() == Status.ACKNOWLEDGEMENT_REQUIRED && lines.equals(attempt.lines())) return attempt;
        Reason cause = attempt.quote() == null ? null : changedEvidence(attempt.lines(), lines);
        return save(attempt.update(Status.ACKNOWLEDGEMENT_REQUIRED, UUID.randomUUID(), cause, lines));
    }

    public synchronized Attempt acknowledge(Context scope, UUID id, long revision, UUID quote) {
        Attempt expected = store.find(scope, id).orElseThrow(Absent::new);
        if (expected.status() != Status.ACKNOWLEDGEMENT_REQUIRED || expected.revision() != revision
                || quote == null || !quote.equals(expected.quote())) throw new Conflict();
        Attempt attempt = inspect(scope, id);
        if (attempt.revision() != revision) throw new Conflict();
        return reserve(save(attempt.update(Status.RESERVING, quote, null, attempt.lines())));
    }

    public synchronized Attempt cancel(Context scope, UUID id, long revision) {
        Attempt attempt = store.find(scope, id).orElseThrow(Absent::new);
        if (store.claim(scope, id).isPresent()) throw new Conflict();
        if ((attempt.terminal() || attempt.status() == Status.RECOVERY_REQUIRED)
                && attempt.reason() != Reason.CUSTOMER_CANCELLED) throw new Conflict();
        if (attempt.terminal()) return attempt;
        if (attempt.revision() != revision) throw new Conflict();
        return invalidate(attempt, Reason.CUSTOMER_CANCELLED);
    }

    private Current current(Attempt attempt) {
        var cart = observations.cart(attempt.context());
        if (cart.isEmpty()) return new Current(null, Reason.EVIDENCE_UNAVAILABLE);
        if (cart.get().revision() != attempt.cartRevision()
                || !cart.get().items().containsAll(attempt.lines().stream().map(Line::item).toList())
                || cart.get().items().size() != attempt.lines().size()) return new Current(null, Reason.CART_CHANGED);
        var lines = new ArrayList<Line>();
        for (Line line : attempt.lines()) {
            var observed = observations.commercial(line.item());
            if (observed.failure() != null) return new Current(null, observed.failure());
            lines.add(line.with(observed.evidence()));
        }
        return new Current(lines, null);
    }

    private Attempt reserve(Attempt attempt) {
        for (int index = 0; index < attempt.lines().size(); index++) {
            Line line = attempt.lines().get(index);
            if (line.stage() == Stage.HELD) continue;
            if (line.stage() == Stage.NEW) {
                attempt = change(attempt, index, Stage.PLANNED);
                line = attempt.lines().get(index);
            }
            Hold observed = inventory.reconcileReserve(attempt, line);
            if (observed.state() == HoldState.ABSENT) observed = inventory.reserve(attempt, line);
            if (observed.state() == HoldState.UNKNOWN) return attempt;
            if (observed.state() != HoldState.COMMITTED) return invalidate(attempt, Reason.ALLOCATION_FAILED);
            attempt = change(attempt, index, Stage.HELD);
        }
        var latest = current(attempt);
        if (latest.failure() != null) return invalidate(attempt, latest.failure());
        if (!attempt.lines().equals(latest.lines())) return invalidate(attempt, changedEvidence(attempt.lines(), latest.lines()));
        for (Line line : attempt.lines()) {
            HoldState state = inventory.observe(attempt, line).state();
            if (state != HoldState.ACTIVE) return invalidate(attempt, holdFailure(state));
        }
        return save(attempt.update(Status.READY, attempt.quote(), null, attempt.lines()));
    }

    private Attempt invalidate(Attempt attempt, Reason cause) {
        if (attempt.status() != Status.RECOVERY_REQUIRED) {
            attempt = save(attempt.update(Status.RECOVERY_REQUIRED, null, cause, attempt.lines()));
        }
        return cleanup(attempt);
    }

    private Attempt cleanup(Attempt attempt) {
        for (int index = 0; index < attempt.lines().size(); index++) {
            Line line = attempt.lines().get(index);
            if (line.stage() == Stage.NEW || line.stage() == Stage.CLEARED) continue;
            if (line.stage() == Stage.PLANNED) {
                var observed = inventory.reconcileReserve(attempt, line);
                if (observed.state() == HoldState.ABSENT) {
                    attempt = change(attempt, index, Stage.CLEARED);
                    continue;
                }
                if (observed.state() != HoldState.COMMITTED) continue;
            }
            if (line.stage() != Stage.RELEASING) {
                attempt = change(attempt, index, Stage.RELEASING);
                line = attempt.lines().get(index);
            }
            var result = inventory.reconcileRelease(attempt, line);
            if (result.state() == HoldState.ABSENT) result = inventory.release(attempt, line);
            if (result.state() == HoldState.COMMITTED || result.state() == HoldState.EXPIRED
                    || result.state() == HoldState.RELEASED) attempt = change(attempt, index, Stage.CLEARED);
        }
        if (attempt.lines().stream().anyMatch(line -> line.stage() != Stage.NEW && line.stage() != Stage.CLEARED)) {
            return attempt;
        }
        Status terminal = attempt.reason() == Reason.CUSTOMER_CANCELLED ? Status.CANCELLED : Status.INVALIDATED;
        return save(attempt.update(terminal, null, attempt.reason(), attempt.lines()));
    }

    private static Reason holdFailure(HoldState state) {
        return state == HoldState.EXPIRED || state == HoldState.RELEASED
                ? Reason.RESERVATION_ENDED : Reason.EVIDENCE_UNAVAILABLE;
    }

    private static Reason changedEvidence(List<Line> old, List<Line> current) {
        for (int index = 0; index < old.size(); index++) {
            if (!old.get(index).commercial().productEvidence().equals(current.get(index).commercial().productEvidence())) {
                return Reason.PRODUCT_CHANGED;
            }
        }
        return Reason.PRICE_CHANGED;
    }

    private Attempt change(Attempt attempt, int index, Stage stage) {
        var lines = new ArrayList<>(attempt.lines());
        lines.set(index, lines.get(index).with(stage));
        return save(attempt.update(attempt.status(), attempt.quote(), attempt.reason(), lines));
    }

    private Attempt save(Attempt attempt) {
        if (!store.update(attempt)) throw new Conflict();
        return attempt;
    }

    public static final class Conflict extends RuntimeException {}
    public static final class Absent extends RuntimeException {}
}
