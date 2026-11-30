package com.enterprise.fashion.ecommerce.customer.adapter.out.persistence;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import com.enterprise.fashion.ecommerce.customer.application.port.out.RegistrationIntentPersistencePort;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent.Id;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent.IdempotencyKey;
import com.enterprise.fashion.ecommerce.customer.domain.model.RegistrationIntent.ProtectedScope;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** Uses the transaction manager's own JDBC data source. Explicitly composed for closed validation. */
public final class JdbcRegistrationIntentAdapter implements RegistrationIntentPersistencePort {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final TransactionTemplate observations;
    private final Clock clock;
    // The high-water mark guards this composition only. Observation does not persist clock state.
    private final AtomicReference<Instant> latestObservedTime = new AtomicReference<>(Instant.MIN);

    public JdbcRegistrationIntentAdapter(DataSourceTransactionManager manager, Clock clock) {
        jdbc = JdbcClient.create(Objects.requireNonNull(manager.getDataSource()));
        transactions = new TransactionTemplate(manager);
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        observations = new TransactionTemplate(manager, transactions);
        observations.setReadOnly(true);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public Outcome accept(ProtectedScope scope, IdempotencyKey key) {
        if (scope == null || key == null) {
            return Outcome.Status.DENIED;
        }
        try {
            return transactions.execute(status -> {
                Instant now = eligibleTime();
                if (now == null) {
                    return Outcome.Status.UNAVAILABLE;
                }
                // This owner-local acceptance fact becomes durable only if the insert commits.
                Instant acceptedAt = now.truncatedTo(ChronoUnit.MICROS);
                Instant expiresAt = acceptedAt.plus(RegistrationIntent.BINDING_DURATION);
                int inserted = binding("""
                        INSERT INTO customer.registration_intent
                            (intent_id, protected_scope, idempotency_key, accepted_at, binding_expires_at)
                        VALUES (:intent, :scope, :key, :accepted, :expires)
                        ON CONFLICT (protected_scope, idempotency_key) DO NOTHING
                        """, scope, key)
                        .param("intent", UUID.randomUUID())
                        .param("accepted", acceptedAt.atOffset(ZoneOffset.UTC))
                        .param("expires", expiresAt.atOffset(ZoneOffset.UTC))
                        .update();
                if (inserted != 0 && inserted != 1) {
                    status.setRollbackOnly();
                    return Outcome.Status.UNCERTAIN;
                }
                // A separate READ COMMITTED statement can see the winner of a concurrent insert.
                var intent = read(scope, key);
                if (intent.isEmpty()) {
                    status.setRollbackOnly();
                    return Outcome.Status.UNCERTAIN;
                }
                Outcome outcome = classify(intent.get(), inserted == 1);
                if (inserted == 1 && !(outcome instanceof Outcome.Accepted)) {
                    status.setRollbackOnly();
                }
                return outcome;
            });
        } catch (TransactionException | DataAccessException failure) {
            // A receipt is emitted only after commit returns. Observe the same binding after failure.
            return Outcome.Status.UNCERTAIN;
        }
    }

    @Override
    public Outcome observe(ProtectedScope scope, IdempotencyKey key) {
        if (scope == null || key == null) {
            return Outcome.Status.DENIED;
        }
        try {
            return observations.execute(status -> read(scope, key)
                    .map(intent -> classify(intent, false)).orElse(Outcome.Status.ABSENT));
        } catch (TransactionException | DataAccessException failure) {
            return Outcome.Status.UNAVAILABLE;
        }
    }

    @Override
    public Outcome recordExpiry(ProtectedScope scope, IdempotencyKey key) {
        if (scope == null || key == null) {
            return Outcome.Status.DENIED;
        }
        try {
            return transactions.execute(status -> {
                var bindingState = read(scope, key);
                if (bindingState.isEmpty()) {
                    return Outcome.Status.ABSENT;
                }
                StoredBinding current = bindingState.get();
                if (current.expired()) {
                    return Outcome.Status.EXPIRED;
                }
                Instant now = eligibleTime();
                if (now == null) {
                    return Outcome.Status.UNAVAILABLE;
                }
                if (now.isBefore(current.intent().bindingExpiresAt())) {
                    return Outcome.Status.NOT_DUE;
                }
                int updated = binding("""
                        UPDATE customer.registration_intent SET expiry_recorded_at = :now
                        WHERE protected_scope = :scope AND idempotency_key = :key
                          AND expiry_recorded_at IS NULL AND binding_expires_at <= :now
                        """, scope, key).param("now", now.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC))
                        .update();
                if (updated == 1 || (updated == 0 && read(scope, key).filter(StoredBinding::expired).isPresent())) {
                    return Outcome.Status.EXPIRED;
                }
                status.setRollbackOnly();
                return Outcome.Status.UNCERTAIN;
            });
        } catch (TransactionException | DataAccessException failure) {
            return Outcome.Status.UNCERTAIN;
        }
    }

    private Outcome classify(StoredBinding binding, boolean inserted) {
        if (binding.expired()) {
            return Outcome.Status.EXPIRED;
        }
        RegistrationIntent intent = binding.intent();
        Instant now = eligibleTime();
        if (now == null) {
            return Outcome.Status.UNAVAILABLE;
        }
        if (!now.isBefore(intent.bindingExpiresAt())) {
            return Outcome.Status.EXPIRY_REQUIRED;
        }
        if (!intent.eligibleAt(now)) {
            return Outcome.Status.INELIGIBLE;
        }
        return inserted ? new Outcome.Accepted(intent) : new Outcome.Existing(intent);
    }

    private Instant eligibleTime() {
        Instant now = clock.instant();
        Instant highWater = latestObservedTime.accumulateAndGet(now,
                (previous, candidate) -> candidate.isAfter(previous) ? candidate : previous);
        return now.isBefore(highWater) ? null : now;
    }

    private Optional<StoredBinding> read(ProtectedScope scope, IdempotencyKey key) {
        return binding("""
                SELECT intent_id, accepted_at, binding_expires_at, expiry_recorded_at IS NOT NULL AS expired
                FROM customer.registration_intent
                WHERE protected_scope = :scope AND idempotency_key = :key
                """, scope, key)
                .query((row, ignored) -> new StoredBinding(new RegistrationIntent(
                        new Id(row.getObject("intent_id", UUID.class)),
                        row.getObject("accepted_at", OffsetDateTime.class).toInstant(),
                        row.getObject("binding_expires_at", OffsetDateTime.class).toInstant()), row.getBoolean("expired")))
                .optional();
    }

    private record StoredBinding(RegistrationIntent intent, boolean expired) {}

    private JdbcClient.StatementSpec binding(String sql, ProtectedScope scope, IdempotencyKey key) {
        return jdbc.sql(sql).param("scope", scope.value()).param("key", key.value());
    }
}
