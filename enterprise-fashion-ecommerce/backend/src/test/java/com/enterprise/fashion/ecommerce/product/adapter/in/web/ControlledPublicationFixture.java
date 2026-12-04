package com.enterprise.fashion.ecommerce.product.adapter.in.web;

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
}
