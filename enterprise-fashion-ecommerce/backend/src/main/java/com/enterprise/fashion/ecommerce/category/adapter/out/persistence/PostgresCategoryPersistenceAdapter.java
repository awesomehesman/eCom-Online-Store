package com.enterprise.fashion.ecommerce.category.adapter.out.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryAuthorizationPort.CategoryTaxonomyScope;
import com.enterprise.fashion.ecommerce.category.application.port.out.CategoryPersistencePort;
import com.enterprise.fashion.ecommerce.category.domain.model.Category;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryId;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLabel;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryLifecycle;
import com.enterprise.fashion.ecommerce.category.domain.model.CategoryPlacement;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * PostgreSQL persistence adapter for Category.
 *
 * <p>Guards verify effective PostgreSQL transaction settings.
 * All-or-nothing write within caller's transaction boundary.
 *
 * <p>F08: Uses ON CONFLICT DO NOTHING with row-count adjudication instead of exception-message parsing.
 * Expected conflicts do not abort the transaction; instead, row-count determines outcome.
 * Unknown constraint violations propagate so the caller can classify the transaction completion.
 *
 * <p>F10 (PostgreSQL integrity): Validates exact prepared display labels and their comparison keys.
 *
 * <p>Uses direct JDBC operations for inserts since Spring Data JDBC's
 * JdbcAggregateTemplate doesn't handle provided UUIDs well.
 */
@Repository
public class PostgresCategoryPersistenceAdapter implements CategoryPersistencePort {

    private final JdbcClient jdbc;

    public PostgresCategoryPersistenceAdapter(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public CategoryCreateResult create(CategoryCreateRequest request) {
        Objects.requireNonNull(request, "Create request required");
        requireWriteTransaction();

        UUID categoryId = request.category().id().value();
        UUID operationId = request.operationId();
        java.time.OffsetDateTime now = java.time.OffsetDateTime.now();

        // F08: Use ON CONFLICT DO NOTHING for operation insert.
        // Row count determines outcome without aborting the transaction.
        // The category_operation table has two unique constraints:
        //   - operation_id (PK): ensures exact replay detection
        //   - category_id (UNIQUE): ensures one operation per category
        int operationRows = jdbc.sql("""
            INSERT INTO category.category_operation
            (operation_id, category_id, taxonomy_scope, principal_reference, display_label, comparison_key, created_at)
            VALUES (:opId, :catId, :scope, :principal, :display, :key, :createdAt)
            ON CONFLICT DO NOTHING
            """)
                .param("opId", operationId)
                .param("catId", categoryId)
                .param("scope", request.taxonomyScope())
                .param("principal", request.principalReference())
                .param("display", request.displayLabel())
                .param("key", request.comparisonKey())
                .param("createdAt", now)
                .update();

        if (operationRows == 0) {
            // Operation insert failed due to conflict. Determine which constraint:
            // Check if this exact operation ID already exists
            boolean operationExists = jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM category.category_operation WHERE operation_id = :opId)
                """)
                    .param("opId", operationId)
                    .query(Boolean.class)
                    .single();

            if (operationExists) {
                // Operation ID already committed - exact replay case
                return new CategoryCreateResult.DuplicateOperation();
            }

            // Category ID already has an operation (different operation ID on same category)
            boolean categoryHasOperation = jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM category.category_operation WHERE category_id = :catId)
                """)
                    .param("catId", categoryId)
                    .query(Boolean.class)
                    .single();

            if (categoryHasOperation) {
                // Different operation on same category - conflict
                return new CategoryCreateResult.DuplicateId();
            }

            throw new DataIntegrityViolationException("Category operation insert failed with unknown conflict");
        }

        // F08: Use ON CONFLICT DO NOTHING for category insert.
        // Category table has two unique constraints:
        //   - category_id (PK): ensures category identity uniqueness
        //   - comparison_key (UNIQUE): ensures semantic label uniqueness at root level
        int categoryRows = jdbc.sql("""
            INSERT INTO category.category
            (category_id, display_label, comparison_key, placement, lifecycle, revision, navigation_eligible)
            VALUES (:id, :display, :key, :placement, :lifecycle, :revision, :navEligible)
            ON CONFLICT DO NOTHING
            """)
                .param("id", categoryId)
                .param("display", request.category().label().display())
                .param("key", request.comparisonKey())
                .param("placement", request.category().placement().name())
                .param("lifecycle", request.category().lifecycle().name())
                .param("revision", request.category().revision())
                .param("navEligible", request.category().navigationEligible())
                .update();

        if (categoryRows == 0) {
            // Category insert failed due to conflict. Determine which constraint:
            boolean categoryExists = jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM category.category WHERE category_id = :id)
                """)
                    .param("id", categoryId)
                    .query(Boolean.class)
                    .single();

            if (categoryExists) {
                // Category ID already exists - should not happen after operation insert succeeded
                // This indicates a constraint violation that needs rollback
                throw new CategoryDuplicateIdException();
            }

            // Comparison key collision
            boolean keyExists = jdbc.sql("""
                SELECT EXISTS(SELECT 1 FROM category.category WHERE comparison_key = :key AND placement = 'ROOT')
                """)
                    .param("key", request.comparisonKey())
                    .query(Boolean.class)
                    .single();

            if (keyExists) {
                // Semantic label collision - needs rollback
                throw new CategoryDuplicateKeyException();
            }

            // Unknown conflict - propagate for rollback
            throw new DataIntegrityViolationException("Category insert failed with unknown conflict");
        }

        // F08: Use ON CONFLICT DO NOTHING for audit insert.
        int auditRows = jdbc.sql("""
            INSERT INTO category.category_audit
            (category_id, operation_id, action, principal_reference, outcome, recorded_at)
            VALUES (:catId, :opId, 'CREATE_CATEGORY', :principal, 'CREATED', :recordedAt)
            ON CONFLICT DO NOTHING
            """)
                .param("catId", categoryId)
                .param("opId", operationId)
                .param("principal", request.principalReference())
                .param("recordedAt", now)
                .update();

        if (auditRows == 0) {
            // Audit insert failed - this indicates a duplicate audit record
            // which should not happen in normal operation. Propagate for rollback.
            throw new DataIntegrityViolationException("Audit record insert failed - duplicate detected");
        }

        return new CategoryCreateResult.Created();
    }

    @Override
    public Optional<Category> load(CategoryId id) {
        Objects.requireNonNull(id, "Category ID required");
        requireSnapshotTransaction();

        return jdbc.sql("""
            SELECT category_id, display_label, comparison_key, placement, lifecycle, revision, navigation_eligible
            FROM category.category
            WHERE category_id = :id
            """)
                .param("id", id.value())
                .query((rs, rowNum) -> categoryRow(rs))
                .optional()
                .map(this::reconstruct);
    }

    @Override
    public Optional<CommittedOperationEvidence> findCommittedOperation(UUID operationId) {
        Objects.requireNonNull(operationId, "Operation ID required");
        requireSnapshotTransaction();

        return jdbc.sql("""
            SELECT o.operation_id, o.category_id AS operation_category_id, o.taxonomy_scope,
                   o.principal_reference, o.display_label AS operation_label, o.comparison_key AS operation_key,
                   o.created_at, c.category_id, c.display_label, c.comparison_key, c.placement,
                   c.lifecycle, c.revision, c.navigation_eligible, a.operation_id AS audit_operation_id,
                   a.category_id AS audit_category_id, a.principal_reference AS audit_principal,
                   a.action, a.outcome, a.recorded_at
            FROM category.category_operation o
            LEFT JOIN category.category c ON c.category_id = o.category_id
            LEFT JOIN category.category_audit a ON a.operation_id = o.operation_id
            WHERE o.operation_id = :opId
            """)
                .param("opId", operationId)
                .query((rs, rowNum) -> reconstructCreation(rs, operationId))
                .optional();
    }

    private CommittedOperationEvidence reconstructCreation(ResultSet row, UUID operationId) throws SQLException {
        var category = reconstruct(categoryRow(row));
        String id = category.id().publicReference();
        String principal = row.getString("principal_reference");
        String scope = row.getString("taxonomy_scope");
        String display = row.getString("operation_label");
        String key = row.getString("operation_key");
        var createdAt = row.getObject("created_at", OffsetDateTime.class);
        if (operationId.version() != 4 || operationId.variant() != 2
                || !operationId.toString().equals(row.getString("operation_id"))
                || !id.equals(row.getString("operation_category_id"))
                || !CategoryTaxonomyScope.CONTROLLED.name().equals(scope)
                || principal == null || principal.isBlank()
                || !category.label().display().equals(display) || !category.label().comparisonKey().equals(key)
                || !operationId.toString().equals(row.getString("audit_operation_id"))
                || !id.equals(row.getString("audit_category_id"))
                || !principal.equals(row.getString("audit_principal"))
                || !"CREATE_CATEGORY".equals(row.getString("action")) || !"CREATED".equals(row.getString("outcome"))
                || createdAt == null || !createdAt.equals(row.getObject("recorded_at", OffsetDateTime.class))) {
            throw new DataIntegrityViolationException("Invalid committed Category creation evidence");
        }
        return new CommittedOperationEvidence(operationId, category.id(), scope, principal, display, key,
                category.reference());
    }

    private static CategoryRow categoryRow(ResultSet row) throws SQLException {
        Boolean navigationEligible = row.getObject("navigation_eligible", Boolean.class);
        if (navigationEligible == null) {
            throw new DataIntegrityViolationException("Missing stored Category navigation eligibility");
        }
        return new CategoryRow(row.getString("category_id"), row.getString("display_label"),
                row.getString("comparison_key"), row.getString("placement"), row.getString("lifecycle"),
                row.getLong("revision"), navigationEligible);
    }

    private Category reconstruct(CategoryRow row) {
        try {
            CategoryId id = CategoryId.parse(row.categoryId());

            String storedLabel = row.displayLabel();
            CategoryLabel label = CategoryLabel.prepare(storedLabel);
            if (!label.display().equals(storedLabel) || !label.comparisonKey().equals(row.comparisonKey())) {
                throw new DataIntegrityViolationException("Invalid stored Category label or comparison key");
            }

            CategoryPlacement placement = CategoryPlacement.valueOf(row.placement());
            CategoryLifecycle lifecycle = CategoryLifecycle.valueOf(row.lifecycle());

            // Validate CATEGORY-C constraints
            if (placement != CategoryPlacement.ROOT) {
                throw new DataIntegrityViolationException(
                        "Invalid stored placement: CATEGORY-C supports ROOT only");
            }
            if (lifecycle != CategoryLifecycle.CREATED) {
                throw new DataIntegrityViolationException(
                        "Invalid stored lifecycle: CATEGORY-C supports CREATED only");
            }
            if (row.revision() != 1) {
                throw new DataIntegrityViolationException(
                        "Invalid stored revision: CATEGORY-C roots have revision 1");
            }
            if (row.navigationEligible()) {
                throw new DataIntegrityViolationException(
                        "Invalid stored navigation_eligible: CATEGORY-C roots are not navigation eligible");
            }

            return Category.reconstruct(id, label, placement, lifecycle, row.revision(), row.navigationEligible());
        } catch (IllegalArgumentException e) {
            throw new DataIntegrityViolationException("Invalid stored Category", e);
        }
    }

    private void requireWriteTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Category persistence requires an application-owned transaction");
        }
        String readOnly = jdbc.sql("SELECT current_setting('transaction_read_only')").query(String.class).single();
        if (!"off".equals(readOnly)) {
            throw new IllegalStateException("Category creation requires a writable transaction");
        }
    }

    private void requireSnapshotTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Category persistence requires an application-owned transaction");
        }
        String isolation = jdbc.sql("SELECT current_setting('transaction_isolation')").query(String.class).single();
        if (!"repeatable read".equals(isolation) && !"serializable".equals(isolation)) {
            throw new IllegalStateException("Category load requires a consistent snapshot transaction");
        }
    }
}
