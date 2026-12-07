package com.enterprise.fashion.ecommerce.product.adapter.out.persistence;

import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.List;

import com.enterprise.fashion.ecommerce.product.domain.model.ProductContent;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductMedia;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductRevision;
import org.springframework.data.domain.Sort;

import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPersistencePort;
import com.enterprise.fashion.ecommerce.product.domain.model.Product;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductAttributeStandard;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductColour;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductFamily;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductId;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductLifecycle;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductSize;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductVariant;
import com.enterprise.fashion.ecommerce.product.domain.model.ProductVariantId;
import com.enterprise.fashion.ecommerce.product.domain.model.VariantConfiguration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jdbc.core.JdbcAggregateTemplate;
import org.springframework.data.relational.core.query.Criteria;
import org.springframework.data.relational.core.query.Query;
import org.springframework.stereotype.Repository;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Create/load and conditional Draft replacement mechanics within application-owned transactions. Guards check the
 * effective PostgreSQL transaction settings, not merely requested Spring isolation metadata.
 * Stored lifecycle is restored state, never publication evidence.
 */
@Repository
public class PostgresProductPersistenceAdapter implements ProductPersistencePort {
    private static final java.util.regex.Pattern APPAREL_SIZE =
            java.util.regex.Pattern.compile("XS|S|M|L|XL|XXL|XXXL");
    private static final java.util.regex.Pattern FOOTWEAR_SIZE =
            java.util.regex.Pattern.compile("(?:[3-9]|1[0-2])(?:\\.5)?|13");

    private final JdbcAggregateTemplate aggregates;
    private final JdbcClient jdbc;

    public PostgresProductPersistenceAdapter(JdbcAggregateTemplate aggregates, JdbcClient jdbc) {
        this.aggregates = Objects.requireNonNull(aggregates);
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    @Override
    public void lockSearchCoverageWitness() {
        requireTransaction(false);
        jdbc.sql("SELECT product.lock_search_coverage_witness()").query((rs, row) -> true).single();
    }

    @Override
    public Optional<CoverageWitness> readSearchCoverageWitness() {
        requireTransaction(true);
        return jdbc.sql("""
                SELECT incarnation, generation FROM product.search_coverage_witness
                WHERE singleton AND generation >= 0 AND generation < 9223372036854775807
                  AND incarnation <> '00000000-0000-0000-0000-000000000000'
                """).query((row, number) -> new CoverageWitness(
                        row.getObject("incarnation", UUID.class), row.getLong("generation"))).optional();
    }

    @Override
    public void create(Product product) {
        Objects.requireNonNull(product);
        requireTransaction(false);
        aggregates.insert(new ProductRow(product.id().value(), product.lifecycle().name(), product.family().value(),
                product.standard().version(), product.sizeApplicable(), product.colourApplicable(),
                product.content() == null ? null : product.content().name(),
                product.content() == null ? null : product.content().description(), product.revision().value()));
        for (ProductVariant variant : product.variants()) {
            VariantConfiguration config = variant.configuration();
            aggregates.insert(new ProductVariantRow(variant.id().value(), variant.productId().value(),
                    config.family().value(), config.standard().version(), config.sizeApplicable(),
                    config.colourApplicable(), config.size() == null ? null : config.size().code(),
                    config.colour() == null ? null : config.colour().code(), variant.fit(), variant.material()));
        }
        int order = 0;
        for (ProductMedia media : product.media()) {
            aggregates.insert(new ProductMediaRow(media.id(), media.productId().value(),
                    media.variantId() == null ? null : media.variantId().value(), media.assetRevision(),
                    media.url(), media.alternativeText(), order++));
        }
    }

    @Override
    public boolean replaceDraft(Product replacement, ProductRevision expectedRevision) {
        Objects.requireNonNull(replacement);
        Objects.requireNonNull(expectedRevision);
        requireTransaction(false);
        requireTransaction(true);
        if (replacement.lifecycle() != ProductLifecycle.DRAFT) {
            throw new IllegalArgumentException("Only Draft representations may be replaced");
        }
        // Validate independently at the port boundary, including pre-V5 NULL stored revisions.
        Product current = load(replacement.id()).orElse(null);
        if (current == null || current.lifecycle() != ProductLifecycle.DRAFT
                || !current.revision().equals(expectedRevision)) { return false; }
        var existingIds = current.variants().stream().map(ProductVariant::id).collect(java.util.stream.Collectors.toSet());
        var replacementIds = replacement.variants().stream().map(ProductVariant::id).collect(java.util.stream.Collectors.toSet());
        if (!replacementIds.containsAll(existingIds) || !current.family().equals(replacement.family())
                || !current.standard().equals(replacement.standard())
                || current.sizeApplicable() != replacement.sizeApplicable()
                || current.colourApplicable() != replacement.colourApplicable()) {
            throw new IllegalArgumentException("Draft replacement must preserve identity and Attribute context");
        }
        int changed = jdbc.sql("""
                UPDATE product.product SET content_name = :name, content_description = :description,
                    representation_revision = :revision
                WHERE product_id = :id AND lifecycle = 'DRAFT'
                    AND (representation_revision = :expected OR representation_revision IS NULL)
                """)
                .param("name", replacement.content() == null ? null : replacement.content().name())
                .param("description", replacement.content() == null ? null : replacement.content().description())
                .param("revision", replacement.revision().value()).param("id", replacement.id().value())
                .param("expected", expectedRevision.value()).update();
        if (changed != 1) { return false; }
        // The parent CAS locks this aggregate through commit. Child changes cannot race another
        // supported writer. NULL revision is supported only after validated legacy reconstruction.
        jdbc.sql("SET CONSTRAINTS product.product_variant_configuration_unique DEFERRED").update();
        for (ProductVariant variant : replacement.variants()) {
            var config = variant.configuration();
            var row = new ProductVariantRow(variant.id().value(), variant.productId().value(),
                    config.family().value(), config.standard().version(), config.sizeApplicable(), config.colourApplicable(),
                    config.size() == null ? null : config.size().code(), config.colour() == null ? null : config.colour().code(),
                    variant.fit(), variant.material());
            if (existingIds.contains(variant.id())) { aggregates.update(row); }
            else { aggregates.insert(row); }
        }
        // Association metadata is replaced in supplied order; Variant rows are never deleted.
        jdbc.sql("DELETE FROM product.product_media WHERE product_id = :id").param("id", replacement.id().value()).update();
        int order = 0;
        for (ProductMedia media : replacement.media()) {
            aggregates.insert(new ProductMediaRow(media.id(), media.productId().value(),
                    media.variantId() == null ? null : media.variantId().value(), media.assetRevision(),
                    media.url(), media.alternativeText(), order++));
        }
        jdbc.sql("SET CONSTRAINTS product.product_variant_configuration_unique IMMEDIATE").update();
        return true;
    }

    @Override
    public Optional<Product> load(ProductId id) {
        Objects.requireNonNull(id);
        requireTransaction(true);
        ProductRow row = aggregates.findById(id.value(), ProductRow.class);
        if (row == null) {
            return Optional.empty();
        }
        return Optional.of(restoreProduct(id, row,
                aggregates.findAll(Query.query(Criteria.where("product_id").is(id.value())), ProductVariantRow.class),
                aggregates.findAll(Query.query(Criteria.where("product_id").is(id.value()))
                        .sort(Sort.by("presentationOrder")), ProductMediaRow.class)));
    }

    @Override
    public List<Product> loadAll(List<ProductId> ids) {
        return loadBatch(ids, false).orElseThrow();
    }

    @Override
    public Optional<List<Product>> loadAllForFilteredSearch(List<ProductId> ids) {
        return loadBatch(ids, true);
    }

    private Optional<List<Product>> loadBatch(List<ProductId> ids, boolean filtered) {
        Objects.requireNonNull(ids);
        ids = List.copyOf(ids);
        if (ids.size() > 100 || new java.util.HashSet<>(ids).size() != ids.size()) {
            throw new IllegalArgumentException("Invalid Product batch");
        }
        requireTransaction(true);
        if (ids.isEmpty()) { return Optional.of(List.of()); }
        var keys = ids.stream().map(ProductId::value).toList();
        var parents = new java.util.HashMap<String, ProductRow>();
        for (ProductRow row : aggregates.findAll(Query.query(Criteria.where("product_id").in(keys)), ProductRow.class)) {
            parents.put(row.productId(), row);
        }
        var variants = new java.util.HashMap<String, List<ProductVariantRow>>();
        Iterable<ProductVariantRow> variantRows = filtered ? boundedSearchVariants(keys)
                : aggregates.findAll(Query.query(Criteria.where("product_id").in(keys)), ProductVariantRow.class);
        for (ProductVariantRow row : variantRows) {
            if (filtered && (row.variantId() == null || row.family() == null)) return Optional.empty();
            variants.computeIfAbsent(row.productId(), key -> new ArrayList<>()).add(row);
        }
        var media = new java.util.HashMap<String, List<ProductMediaRow>>();
        for (ProductMediaRow row : aggregates.findAll(Query.query(Criteria.where("product_id").in(keys))
                .sort(Sort.by("presentationOrder")), ProductMediaRow.class)) {
            media.computeIfAbsent(row.productId(), key -> new ArrayList<>()).add(row);
        }
        var result = new ArrayList<Product>();
        for (ProductId id : ids) {
            ProductRow row = parents.get(id.value());
            if (row != null) {
                result.add(restoreProduct(id, row, variants.getOrDefault(id.value(), List.of()), media.getOrDefault(id.value(), List.of())));
            }
        }
        return Optional.of(List.copyOf(result));
    }

    private List<ProductVariantRow> boundedSearchVariants(List<String> keys) {
        // Fetch at most 22 per owner. The sentinel carries no Variant facts and is never hydrated.
        return jdbc.sql("""
                SELECT c.product_id AS "productId", CASE WHEN v.position <= 21 THEN v.variant_id END AS "variantId",
                       CASE WHEN v.position <= 21 THEN v.family END AS family,
                       CASE WHEN v.position <= 21 THEN v.attribute_standard_version END AS "attributeStandardVersion",
                       CASE WHEN v.position <= 21 THEN v.size_applicable END AS "sizeApplicable",
                       CASE WHEN v.position <= 21 THEN v.colour_applicable END AS "colourApplicable",
                       CASE WHEN v.position <= 21 THEN v.size_code END AS "sizeCode",
                       CASE WHEN v.position <= 21 THEN v.colour_code END AS "colourCode",
                       CASE WHEN v.position <= 21 THEN v.fit END AS fit,
                       CASE WHEN v.position <= 21 THEN v.material END AS material
                FROM product.product c
                CROSS JOIN LATERAL (
                    SELECT variant_id, family, attribute_standard_version, size_applicable, colour_applicable,
                           size_code, colour_code, fit, material, row_number() OVER () AS position
                    FROM product.product_variant WHERE product_id = c.product_id
                    LIMIT 22
                ) v
                WHERE c.product_id IN (:ids)
                """).param("ids", keys).query(ProductVariantRow.class).list();
    }

    /** Same strict reconstruction for individual reads and bounded batches; no partial results. */
    private Product restoreProduct(ProductId id, ProductRow row, Iterable<ProductVariantRow> variantRows, Iterable<ProductMediaRow> mediaRows) {
        try {
            var variants = new ArrayList<ProductVariant>();
            for (ProductVariantRow variant : variantRows) {
                variants.add(restoreVariant(variant));
            }
            var storedId = new ProductId(row.productId());
            var family = new ProductFamily(row.family());
            var standard = new ProductAttributeStandard(row.attributeStandardVersion());
            var sizeApplicable = required(row.sizeApplicable());
            var colourApplicable = required(row.colourApplicable());
            var lifecycle = ProductLifecycle.valueOf(row.lifecycle());
            if (!id.equals(storedId)) {
                throw new IllegalArgumentException("Stored Product identity mismatch");
            }
            var media = new ArrayList<ProductMedia>();
            for (ProductMediaRow item : mediaRows) {
                if (item.presentationOrder() == null || item.presentationOrder() != media.size()) {
                    throw new IllegalArgumentException("Invalid stored media order");
                }
                media.add(new ProductMedia(item.mediaId(), new ProductId(item.productId()),
                        item.variantId() == null ? null : new ProductVariantId(item.variantId()),
                        item.assetRevision(), item.url(), item.alternativeText()));
            }
            ProductContent content = null;
            if (row.contentName() != null || row.contentDescription() != null) {
                content = new ProductContent(row.contentName(), row.contentDescription());
            }
            if (row.representationRevision() == null) {
                if (content != null || !media.isEmpty()) {
                    throw new IllegalArgumentException("Missing stored representation revision");
                }
                // Unbackfilled pre-V5 structural rows remain loadable, never accepted or public.
                return Product.reconstruct(storedId, family, standard, sizeApplicable, colourApplicable, lifecycle, variants);
            }
            return Product.reconstruct(storedId, family, standard, sizeApplicable, colourApplicable, lifecycle,
                    variants, content, media, new ProductRevision(row.representationRevision()));
        } catch (IllegalArgumentException | NullPointerException invalid) {
            // No invalid raw values or descriptive content in the outward diagnostic.
            throw new DataIntegrityViolationException("Invalid stored Product aggregate");
        }
    }

    @Override
    public List<ProductId> findProductIdsAfter(ProductId afterExclusive, int limit) {
        return findIdsAfter(afterExclusive, limit, "");
    }

    @Override
    public List<ProductId> findCatalogueCandidateIdsAfter(ProductId afterExclusive, int limit) {
        // Negative lifecycle filtering only. Unknown/corrupt states remain candidates so
        // reconstruction fails closed rather than presenting fabricated empty success.
        return findIdsAfter(afterExclusive, limit, "(lifecycle IS NULL OR lifecycle NOT IN ('DRAFT', 'ARCHIVED'))");
    }

    private List<ProductId> findIdsAfter(ProductId afterExclusive, int limit, String candidateRestriction) {
        if (limit < 1 || limit > 101) {
            throw new IllegalArgumentException("Product ID query limit must be between 1 and 101");
        }
        requireTransaction(true);
        var conditions = new ArrayList<String>();
        if (!candidateRestriction.isEmpty()) {
            conditions.add(candidateRestriction);
        }
        if (afterExclusive != null) {
            conditions.add("convert_to(product_id, 'UTF8') > convert_to(:after, 'UTF8')");
        }
        // Shared byte ordering; no offset or database-default linguistic collation.
        String query = "SELECT product_id FROM product.product "
                + (conditions.isEmpty() ? "" : "WHERE " + String.join(" AND ", conditions) + " ")
                + "ORDER BY convert_to(product_id, 'UTF8') ASC LIMIT :limit";
        var statement = jdbc.sql(query).param("limit", limit);
        if (afterExclusive != null) {
            statement = statement.param("after", afterExclusive.value());
        }
        return statement.query((row, number) -> new ProductId(row.getString("product_id"))).list();
    }

    private void requireTransaction(boolean snapshot) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Product persistence requires an application-owned transaction");
        }
        if (snapshot) {
            String isolation = jdbc.sql("SELECT current_setting('transaction_isolation')").query(String.class).single();
            if (!"repeatable read".equals(isolation) && !"serializable".equals(isolation)) {
                throw new IllegalStateException("Product load requires a consistent snapshot transaction");
            }
        } else if (!"off".equals(jdbc.sql("SELECT current_setting('transaction_read_only')").query(String.class).single())) {
            throw new IllegalStateException("Product creation requires a writable transaction");
        }
    }

    private ProductVariant restoreVariant(ProductVariantRow row) {
        ProductFamily family = new ProductFamily(row.family());
        ProductAttributeStandard standard = new ProductAttributeStandard(row.attributeStandardVersion());
        // Validate exact storage spellings BEFORE the normalizing domain constructors run.
        if (row.colourCode() != null && !"BLACK".equals(row.colourCode())) {
            throw new IllegalArgumentException("Noncanonical stored Colour");
        }
        String size = row.sizeCode();
        if (size != null) {
            boolean canonical = family.equals(ProductFamily.APPAREL)
                    ? APPAREL_SIZE.matcher(size).matches()
                    : family.equals(ProductFamily.FOOTWEAR)
                        ? FOOTWEAR_SIZE.matcher(size).matches() : "ONE_SIZE".equals(size);
            if (!canonical) {
                throw new IllegalArgumentException("Noncanonical stored Size");
            }
        }
        var config = new VariantConfiguration(family, standard, required(row.sizeApplicable()),
                required(row.colourApplicable()), size == null ? null : new ProductSize(family, size),
                row.colourCode() == null ? null : new ProductColour(row.colourCode()));
        return new ProductVariant(new ProductVariantId(row.variantId()), new ProductId(row.productId()),
                config, row.fit(), row.material());
    }

    private boolean required(Boolean value) {
        if (value == null) {
            throw new IllegalArgumentException("Missing stored applicability");
        }
        return value;
    }

    @Override
    public boolean updateLifecycle(ProductId id, ProductRevision expectedRevision,
            ProductLifecycle expected, ProductLifecycle target) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(expectedRevision);
        Objects.requireNonNull(expected);
        Objects.requireNonNull(target);
        requireTransaction(false);
        int updated = jdbc.sql("""
                UPDATE product.product SET lifecycle = :target
                WHERE product_id = :id AND lifecycle = :expected AND representation_revision = :revision
                """)
                .param("target", target.name())
                .param("id", id.value())
                .param("expected", expected.name())
                .param("revision", expectedRevision.value())
                .update();
        return updated == 1;
    }
}
