package com.enterprise.fashion.ecommerce.category.adapter.out.persistence;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Category audit row mapping for create audit records.
 */
@Table(schema = "category", name = "category_audit")
record CategoryAuditRow(
        @Id @Column("audit_id") Long auditId,
        @Column("category_id") String categoryId,
        @Column("operation_id") String operationId,
        @Column("action") String action,
        @Column("principal_reference") String principalReference,
        @Column("outcome") String outcome,
        @Column("recorded_at") Instant recordedAt
) {
    static CategoryAuditRow forCreate(String categoryId, String operationId,
                                       String principalReference, Instant recordedAt) {
        return new CategoryAuditRow(null, categoryId, operationId, "CREATE_CATEGORY",
                principalReference, "CREATED", recordedAt);
    }
}
