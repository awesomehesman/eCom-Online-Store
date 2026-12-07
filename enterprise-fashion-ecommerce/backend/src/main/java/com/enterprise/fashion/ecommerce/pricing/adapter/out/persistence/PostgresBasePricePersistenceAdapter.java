package com.enterprise.fashion.ecommerce.pricing.adapter.out.persistence;

import java.math.BigDecimal;
import java.sql.Types;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePricePersistencePort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceOperationAuditPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Action;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Authorized;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort.Intent;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Currency;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Money;
import com.enterprise.fashion.ecommerce.pricing.domain.model.SelectVariantBasePrice;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.State;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Bounded JdbcClient history/head mechanics under ADR-0018: immutable revision insertion
 * and conditional head mutation cannot use unrestricted aggregate save semantics.
 * Application owns transactions; this adapter only requires them. No Product table access.
 */
@Repository
public class PostgresBasePricePersistenceAdapter implements BasePricePersistencePort, BasePriceOperationAuditPort {
    private final JdbcClient jdbc;
    public PostgresBasePricePersistenceAdapter(JdbcClient jdbc) { this.jdbc = Objects.requireNonNull(jdbc); }

    // Seek to the head in revision-key order and check equality after LIMIT. A plain equality
    // can make PostgreSQL choose the Variant/predecessor index and filter an entire history.
    static final String SEARCH_HEADS = """
        SELECT q.ordinal,
               (s.variant_reference IS NOT NULL)::int + (r.revision IS NOT NULL)::int
                   + (a.operation_id IS NOT NULL)::int AS matched_rows,
               s.variant_reference IS NULL AS missing,
               a.operation_id, a.action,
               CASE WHEN s.product_reference = q.product_ref AND r.product_reference = q.product_ref
                    AND a.product_reference = q.product_ref AND a.variant_reference = q.variant_ref
                    AND a.revision = r.revision AND r.currency = 'ZAR' AND r.insertion_transaction IS NOT NULL
                    AND ((a.action = 'INITIALIZE' AND r.kind = 'ASSIGN' AND r.previous_revision IS NULL)
                      OR (a.action = 'REPLACE' AND r.kind = 'ASSIGN' AND r.previous_revision IS NOT NULL)
                      OR (a.action = 'WITHDRAW' AND r.kind = 'WITHDRAW' AND r.previous_revision IS NOT NULL))
                    THEN true ELSE false END AS proven,
               CASE WHEN r.kind = 'ASSIGN' AND r.currency = 'ZAR'
                    AND r.amount > 0 AND r.amount < 1e30::numeric
                    THEN CASE WHEN scale(trim_scale(r.amount)) <= 30
                              THEN trim_scale(r.amount)::text END
                    END AS bounded_amount
          FROM unnest(CAST(:products AS text[]), CAST(:variants AS text[]))
               WITH ORDINALITY AS q(product_ref, variant_ref, ordinal)
          LEFT JOIN LATERAL (
              SELECT variant_reference, product_reference, head_revision
                FROM pricing.base_price_subject
               WHERE variant_reference = q.variant_ref OFFSET 0
          ) s ON TRUE
          LEFT JOIN LATERAL (
              SELECT revision, product_reference, previous_revision, kind, amount, currency, insertion_transaction
                FROM pricing.base_price_revision
               WHERE variant_reference = s.variant_reference AND revision >= s.head_revision COLLATE "C"
               ORDER BY revision COLLATE "C" LIMIT 1
          ) r ON r.revision = s.head_revision
          LEFT JOIN LATERAL (
              SELECT operation_id, action, product_reference, variant_reference, revision
                FROM pricing.base_price_operation_audit
               WHERE operation_id = CASE WHEN octet_length(r.revision) = 36
                      AND r.revision ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
                     THEN CAST(r.revision AS uuid) END OFFSET 0
          ) a ON TRUE
         ORDER BY q.ordinal
        """;

    @Override
    public List<SearchHeadRow> readSearchHeads(List<Subject> subjects, long deadlineNanos) {
        long remaining = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
        if (subjects.isEmpty() || subjects.size() > SearchBasePriceEvidence.MAX_SUBJECTS
                || remaining <= 1 || Thread.currentThread().isInterrupted()) return List.of();
        if (!TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Pricing Search requires an owner read-only transaction");
        }
        long lifetime = Math.min(remaining, 500);
        jdbc.sql("""
                SELECT set_config('transaction_timeout', :lifetime, true),
                       set_config('statement_timeout', :statement, true),
                       set_config('lock_timeout', :lock, true)
                """).param("lifetime", lifetime + "ms")
                .param("statement", (lifetime - Math.max(1, lifetime / 10)) + "ms")
                .param("lock", (lifetime / 2) + "ms")
                .query((rs, row) -> true).single();
        transaction(true);
        remaining = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
        if (remaining <= 1 || Thread.currentThread().isInterrupted()) return List.of();
        jdbc.sql("""
                SELECT set_config('statement_timeout', :statement, true),
                       set_config('lock_timeout', :lock, true)
                """).param("statement", (remaining - Math.max(1, remaining / 10)) + "ms")
                .param("lock", (remaining / 2) + "ms")
                .query((rs, row) -> true).single();
        if (deadlineNanos - System.nanoTime() <= 0 || Thread.currentThread().isInterrupted()) return List.of();
        return searchStatement(SEARCH_HEADS, subjects).query((rs, row) -> new SearchHeadRow(
                rs.getInt("ordinal"), rs.getInt("matched_rows"), searchOutcome(rs))).list();
    }

    JdbcClient.StatementSpec searchStatement(String sql, List<Subject> subjects) {
        return jdbc.sql(sql)
                .param("products", subjects.stream().map(Subject::productReference).toArray(String[]::new), Types.ARRAY)
                .param("variants", subjects.stream().map(Subject::variantReference).toArray(String[]::new), Types.ARRAY);
    }

    private static SearchBasePriceEvidence.Outcome searchOutcome(java.sql.ResultSet rs) throws java.sql.SQLException {
        if (rs.getBoolean("missing")) return new SearchBasePriceEvidence.Missing();
        if (!rs.getBoolean("proven")) return new SearchBasePriceEvidence.Unresolved();
        var action = SearchBasePriceEvidence.Action.valueOf(rs.getString("action"));
        var head = new SearchBasePriceEvidence.Head(rs.getObject("operation_id", UUID.class), action);
        if (action == SearchBasePriceEvidence.Action.WITHDRAW) return new SearchBasePriceEvidence.Withdrawn(head);
        String amount = rs.getString("bounded_amount");
        return amount == null ? new SearchBasePriceEvidence.Unresolved()
                : new SearchBasePriceEvidence.Current(new Money(new BigDecimal(amount), Currency.ZAR), head);
    }

    @Override
    public void initialize(Subject subject, String revision, Money money) {
        validate(subject, revision, money);
        transaction(false);
        jdbc.sql("INSERT INTO pricing.base_price_subject(variant_reference, product_reference, head_revision) VALUES (?, ?, ?)")
                .params(subject.variantReference(), subject.productReference(), revision).update();
        insert(subject, null, revision, money, "ASSIGN");
    }

    @Override
    public void replace(Subject subject, String expectedRevision, String revision, Money money) {
        validate(subject, revision, money);
        transaction(false);
        lock(subject, expectedRevision);
        insert(subject, expectedRevision, revision, money, "ASSIGN");
        advance(subject, expectedRevision, revision);
    }

    @Override
    public void withdraw(Subject subject, String expectedRevision, String revision) {
        Objects.requireNonNull(subject);
        if (revision == null || revision.isBlank()) { throw new IllegalArgumentException("Revision required"); }
        transaction(false);
        lock(subject, expectedRevision);
        var prior = jdbc.sql("SELECT revision, previous_revision, kind, amount, currency FROM pricing.base_price_revision WHERE variant_reference = ? AND revision = ?")
                .params(subject.variantReference(), expectedRevision).query((rs, row) -> new Revision(rs.getString("revision"),
                        rs.getString("previous_revision"), rs.getString("kind"), new Money(rs.getBigDecimal("amount"), new Currency(rs.getString("currency"))))).single();
        if (!"ASSIGN".equals(prior.kind())) { throw new RevisionConflict(); }
        insert(subject, expectedRevision, revision, prior.money(), "WITHDRAW");
        advance(subject, expectedRevision, revision);
    }

    @Override
    public List<VariantBasePriceAssignment> load(Subject subject) {
        Objects.requireNonNull(subject);
        transaction(true);
        var heads = jdbc.sql("SELECT product_reference, head_revision FROM pricing.base_price_subject WHERE variant_reference = ?")
                .param(subject.variantReference()).query((rs, row) -> new Head(rs.getString(1), rs.getString(2))).list();
        if (heads.isEmpty()) { return List.of(); }
        Head head = heads.getFirst();
        if (!subject.productReference().equals(head.product())) { throw new IllegalStateException("Pricing subject binding mismatch"); }
        var rows = jdbc.sql("SELECT product_reference, revision, previous_revision, kind, amount, currency FROM pricing.base_price_revision WHERE variant_reference = ? ORDER BY revision COLLATE \"C\"")
                .param(subject.variantReference()).query((rs, row) -> {
                    if (!subject.productReference().equals(rs.getString("product_reference"))) {
                        throw new IllegalStateException("Pricing revision ownership mismatch");
                    }
                    return new Revision(rs.getString("revision"), rs.getString("previous_revision"), rs.getString("kind"),
                            new Money(rs.getBigDecimal("amount"), new Currency(rs.getString("currency"))));
                }).list();
        var byRevision = new HashMap<String, Revision>();
        for (Revision row : rows) {
            if (byRevision.put(row.revision(), row) != null || !("ASSIGN".equals(row.kind()) || "WITHDRAW".equals(row.kind()))) {
                throw new IllegalStateException("Invalid Pricing revision history");
            }
        }
        var visited = new HashSet<String>();
        String cursor = head.revision();
        while (cursor != null) {
            Revision row = byRevision.get(cursor);
            if (row == null || !visited.add(cursor)) { throw new IllegalStateException("Broken Pricing revision chain"); }
            cursor = row.previous();
        }
        if (visited.size() != rows.size() || rows.isEmpty()) { throw new IllegalStateException("Incomplete Pricing revision observation"); }
        var result = rows.stream().map(row -> new VariantBasePriceAssignment(subject, row.revision(), row.money(),
                "WITHDRAW".equals(row.kind()) ? State.WITHDRAWN : row.revision().equals(head.revision()) ? State.CURRENT : State.OBSOLETE)).toList();
        var selection = new SelectVariantBasePrice().select(subject, result);
        if (selection instanceof SelectVariantBasePrice.Invalid || selection instanceof SelectVariantBasePrice.Conflict) {
            throw new IllegalStateException("Inconsistent Pricing observation");
        }
        return result;
    }

    @Override
    public void append(Authorized authorization) {
        transaction(false);
        if (!authorization.validContext()) {
            throw new IllegalArgumentException("Current Pricing audit context required");
        }
        var intent = authorization.intent();
        var association = authorization.association();
        jdbc.sql("""
                INSERT INTO pricing.base_price_operation_audit
                (operation_id, product_reference, variant_reference, action, revision, actor, approver,
                 independent_approval_required, product_lifecycle, product_revision, correlation,
                 decision_reference, assignment_reference, assurance_reference, approval_reference)
                VALUES (:operation, :product, :variant, :action, :revision, :actor, :approver,
                        :independent, :lifecycle, :productRevision, :correlation,
                        :decision, :assignment, :assurance, :approval)
                """).param("operation", intent.operation()).param("product", intent.subject().productReference())
                .param("variant", intent.subject().variantReference()).param("action", intent.action().name())
                .param("revision", intent.revision()).param("actor", authorization.actor().principal())
                .param("approver", authorization.approval() == null ? null : authorization.approval().principal())
                .param("independent", authorization.approval() != null)
                .param("decision", authorization.decisionReference())
                .param("assignment", authorization.actor().assignmentReference())
                .param("assurance", authorization.actor().assuranceReference())
                .param("approval", authorization.approval() == null ? null : authorization.approval().approvalReference())
                .param("lifecycle", association.lifecycle().name()).param("productRevision", association.representationRevision())
                .param("correlation", intent.correlation()).update();
    }

    @Override
    public Optional<Intent> find(UUID operation) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Pricing transaction required");
        }
        return jdbc.sql("""
                SELECT a.product_reference, a.variant_reference, a.action, a.correlation,
                       r.previous_revision, r.amount, r.currency
                  FROM pricing.base_price_operation_audit a
                  JOIN pricing.base_price_revision r
                    ON r.variant_reference = a.variant_reference AND r.revision = a.revision
                 WHERE a.operation_id = :operation
                """).param("operation", operation).query((rs, row) -> {
                    Action action = Action.valueOf(rs.getString("action"));
                    Money money = action == Action.WITHDRAW ? null :
                            new Money(rs.getBigDecimal("amount"), new Currency(rs.getString("currency")));
                    return new Intent(operation, new Subject(rs.getString("product_reference"),
                            rs.getString("variant_reference")), action, rs.getString("previous_revision"),
                            money, rs.getString("correlation"));
                }).optional();
    }

    @Override
    public boolean isCurrentAssignment(Intent intent) {
        transaction(false);
        var subject = intent.subject();
        lock(subject, intent.expectedRevision());
        return jdbc.sql("""
                SELECT kind = 'ASSIGN' FROM pricing.base_price_revision
                 WHERE variant_reference = :variant AND revision = :revision
                """).param("variant", subject.variantReference()).param("revision", intent.expectedRevision())
                .query(Boolean.class).single();
    }

    private void lock(Subject subject, String expected) {
        var rows = jdbc.sql("SELECT product_reference, head_revision FROM pricing.base_price_subject WHERE variant_reference = ? FOR UPDATE")
                .param(subject.variantReference()).query((rs, row) -> new Head(rs.getString(1), rs.getString(2))).list();
        if (rows.isEmpty() || !subject.productReference().equals(rows.getFirst().product()) || !Objects.equals(expected, rows.getFirst().revision())) {
            throw new RevisionConflict();
        }
    }
    private void insert(Subject subject, String previous, String revision, Money money, String kind) {
        jdbc.sql("INSERT INTO pricing.base_price_revision(variant_reference, product_reference, revision, previous_revision, kind, amount, currency) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .param(subject.variantReference()).param(subject.productReference()).param(revision)
                .param(previous).param(kind).param(money.amount()).param(money.currency().code()).update();
    }
    private void advance(Subject subject, String expected, String revision) {
        int changed = jdbc.sql("UPDATE pricing.base_price_subject SET head_revision = ? WHERE variant_reference = ? AND product_reference = ? AND head_revision = ?")
                .params(revision, subject.variantReference(), subject.productReference(), expected).update();
        if (changed != 1) { throw new RevisionConflict(); }
    }
    private void transaction(boolean snapshot) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) { throw new IllegalStateException("Pricing transaction required"); }
        if (snapshot) {
            String isolation = jdbc.sql("SELECT current_setting('transaction_isolation')").query(String.class).single();
            if (!"repeatable read".equals(isolation) && !"serializable".equals(isolation)) {
                throw new IllegalStateException("Pricing snapshot transaction required");
            }
        } else if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Pricing write transaction required");
        }
    }
    private static void validate(Subject subject, String revision, Money money) {
        new VariantBasePriceAssignment(subject, revision, money, State.CURRENT);
    }
    private record Head(String product, String revision) { }
    private record Revision(String revision, String previous, String kind, Money money) { }
}
