package com.enterprise.fashion.ecommerce.category.adapter.out.persistence;

import java.sql.Types;
import javax.sql.DataSource;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.*;
import com.enterprise.fashion.ecommerce.category.application.query.ObserveSearchCategoryEvidence;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLabel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCallback;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.PreparedStatementCreatorFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.RowMapperResultSetExtractor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterUtils;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * PostgreSQL implementation of Category lifecycle store.
 * <p>
 * Implements both {@link Store} (for CategoryLifecycleOperations) and
 * {@link ObserveSearchCategoryEvidence.Store} (for Search evidence observations).
 * Both interfaces share the same underlying SQL implementation with type conversion.
 */
public final class PostgresCategoryLifecycleStore implements Store, ObserveSearchCategoryEvidence.Store {
    private final JdbcClient jdbc;
    private final JdbcTemplate statements;
    private final LongSupplier clock;

    public PostgresCategoryLifecycleStore(DataSource source) {
        this(JdbcClient.create(source), new JdbcTemplate(source), System::nanoTime);
    }

    public PostgresCategoryLifecycleStore(JdbcClient jdbc, JdbcTemplate statements) {
        this(jdbc, statements, System::nanoTime);
    }

    PostgresCategoryLifecycleStore(JdbcClient jdbc, JdbcTemplate statements, LongSupplier clock) {
        this.jdbc = java.util.Objects.requireNonNull(jdbc);
        this.statements = java.util.Objects.requireNonNull(statements);
        this.clock = java.util.Objects.requireNonNull(clock);
    }

    @Override
    public void budget(long deadline) {
        requireTransaction();
        configure(deadline, true);
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Category lifecycle requires an owner transaction");
        }
    }

    private long remaining(long deadline) {
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - clock.getAsLong());
        if (remaining < 1 || Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("Category database budget exhausted");
        }
        return remaining;
    }

    private Allowance configure(long deadline, boolean transaction) {
        // Reserve half the measured allowance for settings transport and scheduling.
        long statement = remaining(deadline) / 2;
        long lock = Math.min(225, statement / 2);
        if (lock < 1) throw new IllegalStateException("Category database budget exhausted");
        String settings = """
                SELECT set_config('statement_timeout', LEAST(:statement, COALESCE(NULLIF(
                           (SELECT setting::bigint FROM pg_settings WHERE name = 'statement_timeout'), 0),
                           :statement)) || 'ms', true),
                       set_config('lock_timeout', LEAST(:lock, COALESCE(NULLIF(
                           (SELECT setting::bigint FROM pg_settings WHERE name = 'lock_timeout'), 0),
                           :lock)) || 'ms', true)
                """;
        if (transaction) settings += """
                , set_config('transaction_timeout', LEAST(:statement, COALESCE(NULLIF(
                    (SELECT setting::bigint FROM pg_settings WHERE name = 'transaction_timeout'), 0),
                    :statement)) || 'ms', true)
                """;
        jdbc.sql(settings).param("statement", statement).param("lock", lock)
                .query((row, index) -> row.getString(1)).single();
        var allowance = new Allowance(statement, lock);
        checkAllowance(deadline, allowance);
        return allowance;
    }

    private record Allowance(long statement, long lock) {}

    private void checkAllowance(long deadline, Allowance allowance) {
        long available = remaining(deadline);
        if (allowance.statement() > available || allowance.lock() > available / 2) {
            throw new IllegalStateException("Category SQL timeout allowance no longer fits");
        }
    }

    private <T> T execute(String sql, MapSqlParameterSource params, long deadline, Allowance allowance,
                          PreparedStatementCallback<T> execution) {
        var parsed = NamedParameterUtils.parseSqlStatement(sql);
        var factory = new PreparedStatementCreatorFactory(NamedParameterUtils.substituteNamedParameters(parsed, params),
                NamedParameterUtils.buildSqlParameterList(parsed, params));
        var bindings = factory.newPreparedStatementSetter(NamedParameterUtils.buildValueArray(parsed, params, null));
        PreparedStatementCreator prepared = connection -> connection.prepareStatement(factory.getSql());
        return statements.execute(prepared, statement -> {
            bindings.setValues(statement);
            // The statement is already prepared, bound and owned by JdbcTemplate for cleanup.
            checkAllowance(deadline, allowance);
            return execution.doInPreparedStatement(statement);
        });
    }

    private <T> List<T> query(String sql, MapSqlParameterSource params, long deadline, Allowance allowance,
                              RowMapper<T> mapper) {
        return execute(sql, params, deadline, allowance, statement -> {
            try (var rows = statement.executeQuery()) {
                return new RowMapperResultSetExtractor<>(mapper).extractData(rows);
            }
        });
    }

    private static <T> java.util.Optional<T> optional(List<T> rows) {
        return java.util.Optional.ofNullable(org.springframework.dao.support.DataAccessUtils.singleResult(rows));
    }

    @Override
    public void lock(long deadline) {
        requireTransaction();
        var initial = configure(deadline, true);
        var empty = new MapSqlParameterSource();
        String isolation = org.springframework.dao.support.DataAccessUtils.requiredSingleResult(
                query("SHOW transaction_isolation", empty, deadline, initial, (row, index) -> row.getString(1)));
        if (!"read committed".equals(isolation)) {
            throw new IllegalStateException("Category lifecycle adjudication requires read committed");
        }
        var allowance = configure(deadline, false);
        org.springframework.dao.support.DataAccessUtils.requiredSingleResult(
                query("SELECT singleton FROM category.lifecycle_lock WHERE singleton FOR UPDATE",
                        empty, deadline, allowance, (row, index) -> row.getBoolean(1)));
    }

    @Override
    public Stored find(UUID operation, long deadline) {
        var allowance = configure(deadline, false);
        return optional(query("""
                SELECT o.*, a.outcome FROM category.lifecycle_operation o
                LEFT JOIN category.lifecycle_audit a USING (operation_id)
                WHERE o.operation_id = :operation
                """, new MapSqlParameterSource("operation", operation), deadline, allowance, (row, index) -> {
            Action action;
            Code outcome;
            Code expected;
            try {
                action = Action.valueOf(row.getString("action"));
                outcome = Code.valueOf(row.getString("outcome"));
                expected = CategoryLifecycleOperations.success(action);
            } catch (IllegalArgumentException | NullPointerException invalid) {
                throw new InvalidCommittedEvidence();
            }
            var scope = new Scope(row.getString("principal_reference"), row.getString("taxonomy_scope"),
                    action, row.getString("product_id"), row.getObject("source_category", UUID.class),
                    row.getObject("target_category", UUID.class), row.getObject("operation_id", UUID.class),
                    row.getLong("expected_revision"), null);
            long revision = row.getLong("revision");
            if (revision != scope.expectedRevision() + 1 || outcome != expected
                    || !operation.equals(scope.operation())) throw new InvalidCommittedEvidence();
            return new Stored(scope, new Receipt(operation, outcome, revision));
        })).orElse(null);
    }

    @Override
    public Membership membership(String productId, long deadline) {
        var allowance = configure(deadline, false);
        return optional(query("""
                SELECT target_category, revision FROM category.lifecycle_operation
                WHERE product_id = :product ORDER BY revision DESC LIMIT 1
                """, new MapSqlParameterSource("product", productId), deadline, allowance, (row, index) ->
                        new Membership(row.getObject(1, UUID.class), row.getLong(2))))
                .orElse(new Membership(null, 0));
    }

    @Override
    public long navigation(UUID category, long deadline) {
        var allowance = configure(deadline, false);
        return optional(query("""
                SELECT revision FROM category.lifecycle_operation
                WHERE product_id IS NULL AND target_category = :category ORDER BY revision DESC LIMIT 1
                """, new MapSqlParameterSource("category", category), deadline, allowance, (row, index) -> row.getLong(1))).orElse(0L);
    }

    @Override
    public boolean rootExists(UUID id, long deadline) {
        var allowance = configure(deadline, false);
        return optional(query("""
                SELECT display_label, comparison_key FROM category.category
                WHERE category_id = :category AND placement = 'ROOT' AND lifecycle = 'CREATED'
                """, new MapSqlParameterSource("category", id), deadline, allowance, (row, index) -> {
            validateLabel(row.getString(1), row.getString(2));
            return true;
        })).orElse(false);
    }

    @Override
    public List<Root> roots(long deadline) {
        var allowance = configure(deadline, false);
        return query("""
                SELECT c.category_id, c.display_label, c.comparison_key, e.revision
                FROM category.category c JOIN category.lifecycle_operation e
                    ON e.product_id IS NULL AND e.target_category = c.category_id AND e.action = 'ENABLE'
                WHERE c.placement = 'ROOT' AND c.lifecycle = 'CREATED'
                    AND NOT EXISTS (SELECT 1 FROM category.lifecycle_operation w
                        WHERE w.product_id IS NULL AND w.target_category = c.category_id AND w.action = 'WITHDRAW')
                ORDER BY c.comparison_key COLLATE "C", c.category_id LIMIT 101
                """, new MapSqlParameterSource(), deadline, allowance, (row, index) -> {
            UUID id = row.getObject(1, UUID.class);
            if (index == 100) return new Root(id, null, 0);
            new CategoryId(id);
            validateLabel(row.getString(2), row.getString(3));
            return new Root(id, row.getString(2), row.getLong(4));
        });
    }

    /**
     * CategoryLifecycleOperations.Store implementation.
     */
    @Override
    public BatchEvidence batch(BatchRequest request, long deadline) {
        var internal = batchInternal(request, deadline);
        return new BatchEvidence(internal.navigation(), internal.memberships());
    }

    /**
     * ObserveSearchCategoryEvidence.Store implementation.
     * Converts internal types to ObserveSearchCategoryEvidence types.
     */
    public ObserveSearchCategoryEvidence.BatchEvidence batchForSearch(BatchRequest request, long deadline) {
        var internal = batchInternal(request, deadline);

        // Convert NavigationEvidence
        var navState = switch (internal.navigation().state()) {
            case NOT_FOUND -> ObserveSearchCategoryEvidence.NavigationState.NOT_FOUND;
            case NOT_ENABLED -> ObserveSearchCategoryEvidence.NavigationState.NOT_ENABLED;
            case ENABLED -> ObserveSearchCategoryEvidence.NavigationState.ENABLED;
            case WITHDRAWN -> ObserveSearchCategoryEvidence.NavigationState.WITHDRAWN;
        };
        var navigation = new ObserveSearchCategoryEvidence.NavigationEvidence(
                internal.navigation().categoryId(), navState, internal.navigation().revision());

        // Convert MembershipEvidence
        var memberships = internal.memberships().stream()
                .map(m -> new ObserveSearchCategoryEvidence.MembershipEvidence(
                        m.productId(), m.categoryId(), m.revision()))
                .toList();

        return new ObserveSearchCategoryEvidence.BatchEvidence(navigation, memberships);
    }

    private record InternalBatchRow(NavigationEvidence navigation, MembershipEvidence membership) {}
    private record InternalBatchEvidence(NavigationEvidence navigation, List<MembershipEvidence> memberships) {}

    /**
     * Internal batch implementation used by both interfaces.
     */
    private InternalBatchEvidence batchInternal(BatchRequest request, long deadline) {
        var allowance = configure(deadline, false);
        var rows = query("""
                SELECT requested.product_id, m.target_category, COALESCE(m.revision, 0) AS membership_revision,
                       c.category_id, c.display_label, c.comparison_key, n.action,
                       COALESCE(n.revision, 0) AS navigation_revision
                FROM (VALUES (:category)) AS subject(category_id)
                LEFT JOIN unnest(ARRAY[:products]::text[]) WITH ORDINALITY AS requested(product_id, position) ON true
                LEFT JOIN LATERAL (
                    SELECT target_category, revision FROM category.lifecycle_operation
                    WHERE product_id = requested.product_id ORDER BY revision DESC LIMIT 1
                ) m ON true
                LEFT JOIN category.category c ON c.category_id = subject.category_id
                    AND c.placement = 'ROOT' AND c.lifecycle = 'CREATED'
                LEFT JOIN LATERAL (
                    SELECT action, revision FROM category.lifecycle_operation
                    WHERE product_id IS NULL AND target_category = c.category_id ORDER BY revision DESC LIMIT 1
                ) n ON true
                ORDER BY requested.position
                """, new MapSqlParameterSource("products", request.productIds()).addValue("category", request.categoryId()),
                deadline, allowance, (row, index) -> {
                    UUID category = row.getObject("category_id", UUID.class);
                    String action = row.getString("action");
                    NavigationState state;
                    if (category == null) {
                        state = NavigationState.NOT_FOUND;
                    } else {
                        if (index == 0) validateLabel(row.getString("display_label"), row.getString("comparison_key"));
                        state = switch (action) {
                            case null -> NavigationState.NOT_ENABLED;
                            case "ENABLE" -> NavigationState.ENABLED;
                            case "WITHDRAW" -> NavigationState.WITHDRAWN;
                            default -> throw new InvalidCommittedEvidence();
                        };
                    }
                    String product = row.getString("product_id");
                    UUID target = row.getObject("target_category", UUID.class);
                    long revision = row.getLong("membership_revision");
                    if (product == null && (!request.productIds().isEmpty() || target != null || revision != 0)) {
                        throw new InvalidCommittedEvidence();
                    }
                    return new InternalBatchRow(new NavigationEvidence(category == null ? request.categoryId() : category,
                            state, row.getLong("navigation_revision")),
                            product == null ? null : new MembershipEvidence(product, target, revision));
                });
        if (rows.isEmpty()) throw new InvalidCommittedEvidence();
        NavigationEvidence navigation = rows.getFirst().navigation();
        if (rows.stream().anyMatch(row -> !navigation.equals(row.navigation()))) throw new InvalidCommittedEvidence();
        if (request.productIds().isEmpty()) {
            if (rows.size() != 1 || rows.getFirst().membership() != null) throw new InvalidCommittedEvidence();
            return new InternalBatchEvidence(navigation, List.of());
        }
        return new InternalBatchEvidence(navigation, rows.stream().map(InternalBatchRow::membership).toList());
    }

    private static void validateLabel(String display, String key) {
        var label = CategoryLabel.prepare(display);
        if (!label.display().equals(display) || !label.comparisonKey().equals(key)) {
            throw new IllegalStateException("Category root label mismatch");
        }
    }

    @Override
    public void append(Scope scope, Receipt receipt, ProductEvidence evidence, long deadline) {
        var operationAllowance = configure(deadline, false);
        execute("""
                INSERT INTO category.lifecycle_operation
                    (operation_id, principal_reference, action, product_id, source_category, target_category,
                     expected_revision, revision, product_lifecycle, product_revision)
                VALUES (:operation, :principal, :action, :product, :source, :target, :expected, :revision,
                        :productLifecycle, :productRevision)
                """, new MapSqlParameterSource("operation", scope.operation())
                .addValue("principal", scope.principal()).addValue("action", scope.action().name())
                .addValue("product", scope.productId(), Types.VARCHAR).addValue("source", scope.source(), Types.OTHER)
                .addValue("target", scope.target(), Types.OTHER).addValue("expected", scope.expectedRevision())
                .addValue("revision", receipt.revision())
                .addValue("productLifecycle", evidence != null && evidence.lifecycle() != null ? evidence.lifecycle().name() : null,
                        Types.VARCHAR)
                .addValue("productRevision", evidence == null ? null : evidence.revision(), Types.VARCHAR),
                deadline, operationAllowance, statement -> statement.executeUpdate());
        var auditAllowance = configure(deadline, false);
        execute("INSERT INTO category.lifecycle_audit (operation_id, outcome) VALUES (:id, :outcome)",
                new MapSqlParameterSource("id", scope.operation()).addValue("outcome", receipt.outcome().name()),
                deadline, auditAllowance, statement -> statement.executeUpdate());
    }
}
