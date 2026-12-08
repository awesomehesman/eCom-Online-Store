package com.enterprise.fashion.ecommerce.category.adapter.out.persistence;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

/**
 * Category table row mapping.
 */
@Table(schema = "category", name = "category")
record CategoryRow(
        @Id @Column("category_id") String categoryId,
        @Column("display_label") String displayLabel,
        @Column("comparison_key") String comparisonKey,
        @Column("placement") String placement,
        @Column("lifecycle") String lifecycle,
        @Column("revision") long revision,
        @Column("navigation_eligible") boolean navigationEligible
) {}
