package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.CommercialFixture;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.SearchCleanupFixture;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.SyntheticAuthority;
import com.enterprise.fashion.ecommerce.product.application.catalogue.ProductCatalogueQueryService;
import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.*;
import com.enterprise.fashion.ecommerce.product.application.persistence.ProductPersistenceService;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPersistencePort;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Action;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Scope;
import com.enterprise.fashion.ecommerce.product.application.usecase.*;
import com.enterprise.fashion.ecommerce.product.application.usecase.ProductPublicationOperations.*;
import com.enterprise.fashion.ecommerce.product.domain.model.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

abstract class ControlledPublicationFixture {
    private static final String BASE = "/api/v1/products";
    @Autowired TestRestTemplate http;
    @Autowired ProductPersistenceService products;
    @Autowired ProductPersistencePort productStore;
    @Autowired IngestProductImage ingestion;
    @Autowired UpdateDraftProduct updates;
    @Autowired BindProductImageAssociation bindings;
    @Autowired JdbcClient jdbc;
    @Autowired ObjectMapper json;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired ProductPublicationOperations operations;
    @Autowired SyntheticAuthority authority;
    @Autowired AtomicReference<Runnable> beforeAuthorization;

    @Autowired CommercialFixture commercial;
    @Autowired ProductCatalogueQueryService catalogue;

    @Autowired ApplicationContext context;
    @Autowired SearchCleanupFixture cleanupFixture;

    @LocalServerPort int backendPort;

    static String commercialRoute(ProductId product, ProductVariantId variant) {
        return BASE + "/" + product.value() + "/variants/" + variant.value() + "/commercial-detail";
    }

    JsonNode commercialGet(String route) {
        var response = http.getForEntity(route, JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getBody();
    }

    static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    void withdrawSupportingBinding(Product product, ProductMedia media) {
        int inserted = jdbc.sql("""
                INSERT INTO product.product_image_evidence_withdrawal
                    (withdrawal_id, binding_id, withdrawn_at, withdrawal_reason, withdrawal_source,
                     authoritative_acceptance_eligible)
                SELECT :operation, binding_id, clock_timestamp(), 'controlled fixture', 'EXPLICIT_REVOCATION', false
                  FROM product.product_image_association_binding
                 WHERE product_id = :product AND product_revision = :revision AND media_association_id = :media
                """).param("operation", UUID.randomUUID()).param("product", product.id().value())
                .param("revision", product.revision().value()).param("media", media.id()).update();
        assertThat(inserted).isEqualTo(1);
    }

    Command accept(Product product) {
        var command = command(product);
        authority.grant(command, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(product));
        assertThat(operations.accept(command)).isEqualTo(Mutation.COMMITTED);
        return command;
    }

    static Command command(Product product) {
        return new Command(UUID.randomUUID(), new Scope(product.id(), product.revision()), "test-publication");
    }

    static TransactionTemplate transaction(PlatformTransactionManager manager) {
        var transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return transaction;
    }

    Product fixture(String prefix) throws Exception {
        return fixture(prefix, false);
    }

    Product fixture(String prefix, boolean includeVariantImage) throws Exception {
        return fixture(prefix, includeVariantImage, false);
    }

    Product fixture(String prefix, boolean includeVariantImage, boolean multipleVariants) throws Exception {
        return fixture(prefix, includeVariantImage, multipleVariants, new ProductContent("Coat", "A winter coat"));
    }

    Product fixture(String prefix, boolean includeVariantImage, boolean multipleVariants,
            ProductContent content) throws Exception {
        var id = new ProductId(prefix + "-" + UUID.randomUUID());
        var draft = new Product(id, ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, multipleVariants, true);
        products.create(draft);
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", output);
        var asset = ingestion.ingest(id, output.toByteArray());
        String mediaId = "hero-" + UUID.randomUUID();
        var media = new ProductMedia(mediaId, id, null, asset.assetRevision(), "https://media.example/hero.png", "Coat");
        var variant = new ProductVariant(new ProductVariantId("variant-" + UUID.randomUUID()), id,
                new VariantConfiguration(ProductFamily.APPAREL, ProductAttributeStandard.INITIAL,
                        multipleVariants, true, multipleVariants ? ProductSize.apparel("M") : null, new ProductColour("BLACK")), null, null);
        List<ProductMedia> images = includeVariantImage
                ? List.of(media, new ProductMedia("variant-image-" + UUID.randomUUID(), id, variant.id(),
                        asset.assetRevision(), "https://media.example/variant.png", "Variant coat"))
                : List.of(media);
        var variants = new java.util.ArrayList<>(List.of(variant));
        if (multipleVariants) {
            variants.add(new ProductVariant(new ProductVariantId("variant-" + UUID.randomUUID()), id,
                    new VariantConfiguration(ProductFamily.APPAREL, ProductAttributeStandard.INITIAL,
                            true, true, ProductSize.apparel("L"), new ProductColour("BLACK")), null, null));
        }
        updates.update(new UpdateDraftProduct.Command(id, draft.revision(),
                content, variants, images));
        Product product = products.load(id).orElseThrow();
        for (var image : images) {
            bindings.bind(new BindProductImageAssociation.Command(id, product.revision(), image.id(), product.revision(),
                    asset.assetId(), asset.assetRevision(), asset.sha256(), image.variantId()));
        }
        authority.subjects.put(id, images.stream().map(image -> new MediaSubject(image.id(),
                asset.assetId().toString(), asset.assetRevision(), product.revision(), image.variantId())).toList());
        return product;
    }

    TransactionTemplate categoryReadTransaction() {
        var reads = new TransactionTemplate(transactionManager);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(true);
        return reads;
    }

    CategoryLifecycleOperations categoryOperations(CategoryLifecycleOperations.Store store,
                                                   CategoryLifecycleOperations.Authority authority) {
        return new CategoryLifecycleOperations(authority, (id, deadline) -> {
            throw new AssertionError("Navigation must not request Product evidence");
        }, store, categoryReadTransaction(), new TransactionTemplate(transactionManager));
    }

    private final List<UUID> categoriesToClean = new java.util.ArrayList<>();

    // ==================== Category Lifecycle Methods ====================

    /**
     * Creates a category directly in the database (bypassing domain operations for test setup).
     * Uses a transaction because FK constraints are DEFERRABLE INITIALLY DEFERRED.
     */
    UUID createCategory(String label) {
        return createCategory(label, UUID.randomUUID());
    }

    UUID createCategory(String label, UUID id) {
        UUID operationId = UUID.randomUUID();
        String comparisonKey = label.toLowerCase();

        // All inserts must be in one transaction because FK constraints are deferred
        var txTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            // Insert category first
            jdbc.sql("""
                    INSERT INTO category.category
                        (category_id, display_label, comparison_key, placement, lifecycle, revision, navigation_eligible)
                    VALUES (:id, :label, :key, 'ROOT', 'CREATED', 1, false)
                    """)
                    .param("id", id)
                    .param("label", label)
                    .param("key", comparisonKey)
                    .update();

            // Insert category_operation (references category)
            jdbc.sql("""
                    INSERT INTO category.category_operation
                        (operation_id, category_id, taxonomy_scope, principal_reference, display_label, comparison_key, created_at)
                    VALUES (:opId, :id, 'CONTROLLED', 'test-fixture', :label, :key, now())
                    """)
                    .param("opId", operationId)
                    .param("id", id)
                    .param("label", label)
                    .param("key", comparisonKey)
                    .update();

            // Insert category_audit (references category_operation)
            jdbc.sql("""
                    INSERT INTO category.category_audit
                        (category_id, operation_id, action, principal_reference, outcome, recorded_at)
                    VALUES (:id, :opId, 'CREATE_CATEGORY', 'test-fixture', 'CREATED', now())
                    """)
                    .param("id", id)
                    .param("opId", operationId)
                    .update();
        });

        categoriesToClean.add(id);
        return id;
    }

    /**
     * Creates and enables a category for navigation.
     */
    UUID createAndEnableCategory(String label) {
        UUID id = createCategory(label);
        enableCategory(id);
        return id;
    }

    /**
     * Enables a category for navigation using lifecycle_operation table.
     * Uses a transaction because FK constraints are DEFERRABLE INITIALLY DEFERRED.
     * Note: navigation_eligible column is NOT updated - navigation state is derived from lifecycle_operation.
     */
    void enableCategory(UUID categoryId) {
        UUID operationId = UUID.randomUUID();

        var txTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            // Get current navigation revision
            Long currentRevision = jdbc.sql("""
                    SELECT COALESCE(MAX(lo.revision), 0)
                    FROM category.lifecycle_operation lo
                    WHERE lo.target_category = :id AND lo.product_id IS NULL
                    """)
                    .param("id", categoryId)
                    .query(Long.class)
                    .optional()
                    .orElse(0L);

            jdbc.sql("""
                    INSERT INTO category.lifecycle_operation
                        (operation_id, principal_reference, action, target_category, expected_revision, revision)
                    VALUES (:opId, 'test-fixture', 'ENABLE', :catId, :expected, :revision)
                    """)
                    .param("opId", operationId)
                    .param("catId", categoryId)
                    .param("expected", currentRevision)
                    .param("revision", currentRevision + 1)
                    .update();

            jdbc.sql("""
                    INSERT INTO category.lifecycle_audit (operation_id, outcome)
                    VALUES (:opId, 'ENABLED')
                    """)
                    .param("opId", operationId)
                    .update();
        });
    }

    /**
     * Withdraws a category from navigation.
     * Uses a transaction because FK constraints are DEFERRABLE INITIALLY DEFERRED.
     * Note: navigation_eligible column is NOT updated - navigation state is derived from lifecycle_operation.
     */
    void withdrawCategory(UUID categoryId) {
        UUID operationId = UUID.randomUUID();

        var txTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            // Get current navigation revision
            Long currentRevision = jdbc.sql("""
                    SELECT COALESCE(MAX(lo.revision), 0)
                    FROM category.lifecycle_operation lo
                    WHERE lo.target_category = :id AND lo.product_id IS NULL
                    """)
                    .param("id", categoryId)
                    .query(Long.class)
                    .optional()
                    .orElse(0L);

            jdbc.sql("""
                    INSERT INTO category.lifecycle_operation
                        (operation_id, principal_reference, action, target_category, expected_revision, revision)
                    VALUES (:opId, 'test-fixture', 'WITHDRAW', :catId, :expected, :revision)
                    """)
                    .param("opId", operationId)
                    .param("catId", categoryId)
                    .param("expected", currentRevision)
                    .param("revision", currentRevision + 1)
                    .update();

            jdbc.sql("""
                    INSERT INTO category.lifecycle_audit (operation_id, outcome)
                    VALUES (:opId, 'WITHDRAWN')
                    """)
                    .param("opId", operationId)
                    .update();
        });
    }

    /**
     * Assigns a product to a category.
     * Uses a transaction because FK constraints are DEFERRABLE INITIALLY DEFERRED.
     */
    void assignProductToCategory(String productId, UUID categoryId) {
        UUID operationId = UUID.randomUUID();

        var txTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            // Get current membership revision for product
            Long currentRevision = jdbc.sql("""
                    SELECT COALESCE(MAX(lo.revision), 0)
                    FROM category.lifecycle_operation lo
                    WHERE lo.product_id = :productId
                    """)
                    .param("productId", productId)
                    .query(Long.class)
                    .optional()
                    .orElse(0L);

            // Get product lifecycle and revision for audit
            String productLifecycle = jdbc.sql("SELECT lifecycle FROM product.product WHERE product_id = :id")
                    .param("id", productId)
                    .query(String.class)
                    .optional()
                    .orElse("DRAFT");

            String productRevision = jdbc.sql("SELECT representation_revision FROM product.product WHERE product_id = :id")
                    .param("id", productId)
                    .query(String.class)
                    .optional()
                    .orElse(null);

            jdbc.sql("""
                    INSERT INTO category.lifecycle_operation
                        (operation_id, principal_reference, action, product_id, target_category,
                         expected_revision, revision, product_lifecycle, product_revision)
                    VALUES (:opId, 'test-fixture', 'ASSIGN', :productId, :catId, :expected, :revision, :lifecycle, :prodRev)
                    """)
                    .param("opId", operationId)
                    .param("productId", productId)
                    .param("catId", categoryId)
                    .param("expected", currentRevision)
                    .param("revision", currentRevision + 1)
                    .param("lifecycle", productLifecycle)
                    .param("prodRev", productRevision)
                    .update();

            jdbc.sql("""
                    INSERT INTO category.lifecycle_audit (operation_id, outcome)
                    VALUES (:opId, 'ASSIGNED')
                    """)
                    .param("opId", operationId)
                    .update();
        });
    }

    /**
     * Reclassifies a product from one category to another.
     * Uses a transaction because FK constraints are DEFERRABLE INITIALLY DEFERRED.
     */
    void reclassifyProduct(String productId, UUID sourceCategory, UUID targetCategory) {
        UUID operationId = UUID.randomUUID();

        var txTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            Long currentRevision = jdbc.sql("""
                    SELECT COALESCE(MAX(lo.revision), 0)
                    FROM category.lifecycle_operation lo
                    WHERE lo.product_id = :productId
                    """)
                    .param("productId", productId)
                    .query(Long.class)
                    .optional()
                    .orElse(0L);

            String productLifecycle = jdbc.sql("SELECT lifecycle FROM product.product WHERE product_id = :id")
                    .param("id", productId)
                    .query(String.class)
                    .optional()
                    .orElse("DRAFT");

            String productRevision = jdbc.sql("SELECT representation_revision FROM product.product WHERE product_id = :id")
                    .param("id", productId)
                    .query(String.class)
                    .optional()
                    .orElse(null);

            jdbc.sql("""
                    INSERT INTO category.lifecycle_operation
                        (operation_id, principal_reference, action, product_id, source_category, target_category,
                         expected_revision, revision, product_lifecycle, product_revision)
                    VALUES (:opId, 'test-fixture', 'RECLASSIFY', :productId, :source, :target, :expected, :revision, :lifecycle, :prodRev)
                    """)
                    .param("opId", operationId)
                    .param("productId", productId)
                    .param("source", sourceCategory)
                    .param("target", targetCategory)
                    .param("expected", currentRevision)
                    .param("revision", currentRevision + 1)
                    .param("lifecycle", productLifecycle)
                    .param("prodRev", productRevision)
                    .update();

            jdbc.sql("""
                    INSERT INTO category.lifecycle_audit (operation_id, outcome)
                    VALUES (:opId, 'RECLASSIFIED')
                    """)
                    .param("opId", operationId)
                    .update();
        });
    }

    /**
     * Unclassifies a product from a category.
     * Uses a transaction because FK constraints are DEFERRABLE INITIALLY DEFERRED.
     */
    void unclassifyProduct(String productId, UUID sourceCategory) {
        UUID operationId = UUID.randomUUID();

        var txTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            Long currentRevision = jdbc.sql("""
                    SELECT COALESCE(MAX(lo.revision), 0)
                    FROM category.lifecycle_operation lo
                    WHERE lo.product_id = :productId
                    """)
                    .param("productId", productId)
                    .query(Long.class)
                    .optional()
                    .orElse(0L);

            String productLifecycle = jdbc.sql("SELECT lifecycle FROM product.product WHERE product_id = :id")
                    .param("id", productId)
                    .query(String.class)
                    .optional()
                    .orElse("DRAFT");

            String productRevision = jdbc.sql("SELECT representation_revision FROM product.product WHERE product_id = :id")
                    .param("id", productId)
                    .query(String.class)
                    .optional()
                    .orElse(null);

            jdbc.sql("""
                    INSERT INTO category.lifecycle_operation
                        (operation_id, principal_reference, action, product_id, source_category,
                         expected_revision, revision, product_lifecycle, product_revision)
                    VALUES (:opId, 'test-fixture', 'UNCLASSIFY', :productId, :source, :expected, :revision, :lifecycle, :prodRev)
                    """)
                    .param("opId", operationId)
                    .param("productId", productId)
                    .param("source", sourceCategory)
                    .param("expected", currentRevision)
                    .param("revision", currentRevision + 1)
                    .param("lifecycle", productLifecycle)
                    .param("prodRev", productRevision)
                    .update();

            jdbc.sql("""
                    INSERT INTO category.lifecycle_audit (operation_id, outcome)
                    VALUES (:opId, 'UNCLASSIFIED')
                    """)
                    .param("opId", operationId)
                    .update();
        });
    }

    /**
     * Cleans up categories created during tests.
     */
    void cleanupCategories() {
        for (UUID categoryId : categoriesToClean) {
            try {
                // Delete in reverse dependency order
                jdbc.sql("DELETE FROM category.lifecycle_audit WHERE operation_id IN " +
                                "(SELECT operation_id FROM category.lifecycle_operation WHERE target_category = :id OR source_category = :id)")
                        .param("id", categoryId)
                        .update();
                jdbc.sql("DELETE FROM category.lifecycle_operation WHERE target_category = :id OR source_category = :id")
                        .param("id", categoryId)
                        .update();
                jdbc.sql("DELETE FROM category.category_audit WHERE category_id = :id")
                        .param("id", categoryId)
                        .update();
                jdbc.sql("DELETE FROM category.category_operation WHERE category_id = :id")
                        .param("id", categoryId)
                        .update();
                jdbc.sql("DELETE FROM category.category WHERE category_id = :id")
                        .param("id", categoryId)
                        .update();
            } catch (Exception ignored) {
                // Best effort cleanup
            }
        }
        categoriesToClean.clear();
    }
}
