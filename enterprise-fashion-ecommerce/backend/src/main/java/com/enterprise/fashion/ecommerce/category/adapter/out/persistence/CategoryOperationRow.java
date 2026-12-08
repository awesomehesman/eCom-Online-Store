package com.enterprise.fashion.ecommerce.category.adapter.out.persistence;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Successful Category operation evidence row mapping for idempotent replay.
 *
 * <p>Binds operation ID to exact Category ID, taxonomy scope, actor,
 * and prepared display label. comparison_key is for uniqueness checks only;
 * exact replay requires display_label match.
 */
@Table(schema = "category", name = "category_operation")
record CategoryOperationRow(
        @Id @Column("operation_id") String operationId,
        @Column("category_id") String categoryId,
        @Column("taxonomy_scope") String taxonomyScope,
        @Column("principal_reference") String principalReference,
        @Column("display_label") String displayLabel,
        @Column("comparison_key") String comparisonKey,
        @Column("created_at") Instant createdAt
) {
    static CategoryOperationRow create(String operationId, String categoryId, String taxonomyScope,
                                        String principalReference, String displayLabel, String comparisonKey) {
        return new CategoryOperationRow(operationId, categoryId, taxonomyScope,
                principalReference, displayLabel, comparisonKey, Instant.now());
    }
}
