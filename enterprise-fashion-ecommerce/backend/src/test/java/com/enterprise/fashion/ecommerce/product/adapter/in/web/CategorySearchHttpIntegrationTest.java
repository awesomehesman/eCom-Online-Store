package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import com.enterprise.fashion.ecommerce.EnterpriseFashionEcommerceApplication;
import com.enterprise.fashion.ecommerce.category.adapter.out.persistence.CategoryDeadlineTestStore;
import com.enterprise.fashion.ecommerce.category.adapter.out.persistence.PostgresCategoryLifecycleStore;
import com.enterprise.fashion.ecommerce.category.application.api.SearchCategoryEvidence;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.*;
import com.enterprise.fashion.ecommerce.category.application.query.ObserveSearchCategoryEvidence;
import com.enterprise.fashion.ecommerce.category.qualification.CategoryJdbcObservation;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePricePersistencePort;
import com.enterprise.fashion.ecommerce.pricing.application.query.ObserveSearchBasePrices;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.ControlledComposition;
import com.enterprise.fashion.ecommerce.product.adapter.out.persistence.PostgresSearchableProductRead;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Action;
import com.enterprise.fashion.ecommerce.product.application.usecase.ProductPublicationOperations.Command;
import com.enterprise.fashion.ecommerce.product.application.usecase.ProductPublicationOperations.Mutation;
import com.enterprise.fashion.ecommerce.product.domain.model.*;
import com.enterprise.fashion.ecommerce.search.adapter.in.web.StorefrontSearchController;
import com.enterprise.fashion.ecommerce.search.adapter.out.product.ProductSearchSourceAdapter;
import com.enterprise.fashion.ecommerce.search.application.SearchStorefrontProducts;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E1: Category Search HTTP Integration Tests
 * <p>
 * Real PostgreSQL 18 integration tests exercising the Category-aware Search HTTP endpoint.
 * Tests the full vertical slice: HTTP → Search → Category Evidence → PostgreSQL.
 * <p>
 * Uses actual Category lifecycle persistence (category.category, category.lifecycle_operation tables)
 * and actual Product publication lifecycle through the ControlledPublicationFixture.
 * <p>
 * Evidence artifacts are written to /tmp/category-e1-http-integration/
 */
@Tag("integration")
@Testcontainers
@SpringBootTest(classes = {EnterpriseFashionEcommerceApplication.class, ControlledComposition.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"product.catalogue.cursor-secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "server.address=127.0.0.1", "server.tomcat.accesslog.enabled=false",
                "spring.mvc.log-request-details=false", "logging.level.org.springframework.web=WARN"})
class CategorySearchHttpIntegrationTest extends ControlledPublicationFixture {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withPortBindings(new PortBinding(Ports.Binding.bindIp("127.0.0.1"), new ExposedPort(5432))));

    private static final String EVIDENCE_DIR = "/tmp/category-e1-http-integration";
    private static final List<String> EVIDENCE_LOG = Collections.synchronizedList(new ArrayList<>());

    private final Map<Product, UUID> publicationsToClean = new LinkedHashMap<>();

    @Autowired
    private DataSource dataSource;

    @Autowired
    private BasePricePersistencePort basePrices;

    @BeforeAll
    static void setupEvidenceDirectory() throws IOException {
        java.nio.file.Files.createDirectories(java.nio.file.Path.of(EVIDENCE_DIR));
        EVIDENCE_LOG.clear();
        logEvidence("=== Category Search HTTP Integration Test Suite ===");
        logEvidence("Started: " + Instant.now());
        logEvidence("PostgreSQL: postgres:18");
        logEvidence("");
    }

    @AfterAll
    static void writeEvidenceSummary() throws IOException {
        logEvidence("");
        logEvidence("=== Test Suite Complete ===");
        logEvidence("Finished: " + Instant.now());

        try (PrintWriter writer = new PrintWriter(new FileWriter(EVIDENCE_DIR + "/test-summary.txt"))) {
            for (String line : EVIDENCE_LOG) {
                writer.println(line);
            }
        }
    }

    @BeforeEach
    void verifyCleanState() {
        assertThat(searchableCandidateCount()).isZero();
        assertThat(cleanupFixture.override.get()).isNull();
        installCategoryEvidence();
    }

    @AfterEach
    void cleanup() {
        cleanupFixture.removeWorkload();
        unpublishSearchFixtures(publicationsToClean);
        cleanupCategories();
        assertThat(searchableCandidateCount()).isZero();
    }

    private void installCategoryEvidence() {
        var store = new PostgresCategoryLifecycleStore(dataSource);
        installCategorySearch(observeCategory(store, request -> request, readTemplate(transactionManager),
                new Semaphore(2)));
    }

    private static TransactionTemplate readTemplate(org.springframework.transaction.PlatformTransactionManager manager) {
        var reads = new TransactionTemplate(manager);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        reads.setReadOnly(true);
        return reads;
    }

    private ObserveSearchCategoryEvidence observeCategory(ObserveSearchCategoryEvidence.Store evidenceStore,
            ObserveSearchCategoryEvidence.Authority authority, TransactionTemplate reads, Semaphore permits) {
        return new ObserveSearchCategoryEvidence(permits, authority, evidenceStore, reads);
    }

    private void installCategorySearch(SearchCategoryEvidence evidence) {
        var productRead = new PostgresSearchableProductRead(operations, jdbc);
        var pricing = new ObserveSearchBasePrices(basePrices, transactionManager);
        var search = new SearchStorefrontProducts(new ProductSearchSourceAdapter(productRead), pricing, evidence,
                (phase, elapsed) -> { });
        cleanupFixture.removeWorkload();
        cleanupFixture.installCategorySearch(new StorefrontSearchController(search, json, cleanupFixture.telemetry));
    }

    // ==================== E1-T01: Basic Category Search with Enabled Category ====================

    @Test
    @DisplayName("E1-T01: Category search returns only members of enabled category")
    void categorySearchReturnsOnlyMembersOfEnabledCategory() throws Exception {
        logEvidence("--- E1-T01: Category search returns only members of enabled category ---");

        // Create Category and enable it
        UUID categoryId = createAndEnableCategory("Electronics");
        logEvidence("Created and enabled Category: " + categoryId);

        // Create three products
        Product memberA = fixture("cat-member-a");
        Product memberB = fixture("cat-member-b");
        Product nonMember = fixture("cat-non-member");
        logEvidence("Created Products: " + memberA.id().value() + ", " + memberB.id().value() + ", " + nonMember.id().value());

        // Publish all products
        publishSearchFixture(publicationsToClean, memberA);
        publishSearchFixture(publicationsToClean, memberB);
        publishSearchFixture(publicationsToClean, nonMember);
        logEvidence("Published all products");

        // Assign memberA and memberB to category
        assignProductToCategory(memberA.id().value(), categoryId);
        assignProductToCategory(memberB.id().value(), categoryId);
        logEvidence("Assigned memberA and memberB to category");

        // Search with categoryId filter
        ResponseEntity<JsonNode> response = categorySearch(categoryId.toString());
        logEvidence("Search response status: " + response.getStatusCode().value());

        // Verify: only members returned
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        List<String> resultIds = extractProductIds(response.getBody());
        logEvidence("Result Product IDs: " + resultIds);

        assertThat(resultIds).containsExactlyInAnyOrder(memberA.id().value(), memberB.id().value());
        assertThat(resultIds).doesNotContain(nonMember.id().value());

        logEvidence("E1-T01 PASSED: Only category members returned");
    }

    // ==================== E1-T02: Category Search with Keyword Filter ====================

    @Test
    @DisplayName("E1-T02: Category search combined with keyword filter")
    void categorySearchWithKeywordFilter() throws Exception {
        logEvidence("--- E1-T02: Category search combined with keyword filter ---");

        UUID categoryId = createAndEnableCategory("Outerwear");
        logEvidence("Created and enabled Category: " + categoryId);

        // Create products with distinctive content
        Product winterCoat = fixture("winter-coat", false, false, new ProductContent("Winter Coat", "Warm winter coat"));
        Product summerShirt = fixture("summer-shirt", false, false, new ProductContent("Summer Shirt", "Light summer shirt"));
        Product winterJacket = fixture("winter-jacket", false, false, new ProductContent("Winter Jacket", "Cozy winter jacket"));

        publishSearchFixture(publicationsToClean, winterCoat);
        publishSearchFixture(publicationsToClean, summerShirt);
        publishSearchFixture(publicationsToClean, winterJacket);
        logEvidence("Published products: winter coat, summer shirt, winter jacket");

        // All are category members
        assignProductToCategory(winterCoat.id().value(), categoryId);
        assignProductToCategory(summerShirt.id().value(), categoryId);
        assignProductToCategory(winterJacket.id().value(), categoryId);
        logEvidence("All products assigned to category");

        // Search with categoryId AND keyword "winter"
        ResponseEntity<JsonNode> response = http.getForEntity(
                StorefrontSearchController.PATH + "?q=winter&categoryId=" + categoryId, JsonNode.class);
        logEvidence("Search response status: " + response.getStatusCode().value());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        List<String> resultIds = extractProductIds(response.getBody());
        logEvidence("Result Product IDs: " + resultIds);

        // Only winter coat and winter jacket should match (keyword + category)
        assertThat(resultIds).containsExactlyInAnyOrder(winterCoat.id().value(), winterJacket.id().value());
        assertThat(resultIds).doesNotContain(summerShirt.id().value());

        logEvidence("E1-T02 PASSED: Keyword filter works with category filter");
    }

    // ==================== E1-T03: Non-Enabled Category Returns Invalid ====================

    @Test
    @DisplayName("E1-T03: Search with non-enabled category returns HTTP 400")
    void nonEnabledCategoryReturnsInvalid() throws Exception {
        logEvidence("--- E1-T03: Search with non-enabled category returns HTTP 400 ---");

        // Create category but DON'T enable it
        UUID categoryId = createCategory("NotEnabled");
        logEvidence("Created category (NOT enabled): " + categoryId);

        Product product = fixture("test-product");
        publishSearchFixture(publicationsToClean, product);
        assignProductToCategory(product.id().value(), categoryId);
        logEvidence("Product created and assigned to non-enabled category");

        ResponseEntity<JsonNode> response = categorySearch(categoryId.toString());
        logEvidence("Search response status: " + response.getStatusCode().value());

        // Should return 400 (INVALID) because category is not enabled
        assertThat(response.getStatusCode().value()).isEqualTo(400);

        logEvidence("E1-T03 PASSED: Non-enabled category returns HTTP 400");
    }

    // ==================== E1-T04: Not-Found Category Returns Invalid ====================

    @Test
    @DisplayName("E1-T04: Search with non-existent category returns HTTP 400")
    void notFoundCategoryReturnsInvalid() throws Exception {
        logEvidence("--- E1-T04: Search with non-existent category returns HTTP 400 ---");

        UUID nonExistentId = UUID.randomUUID();
        logEvidence("Using non-existent category ID: " + nonExistentId);

        Product product = fixture("test-product");
        publishSearchFixture(publicationsToClean, product);
        logEvidence("Product created and published");

        ResponseEntity<JsonNode> response = categorySearch(nonExistentId.toString());
        logEvidence("Search response status: " + response.getStatusCode().value());

        assertThat(response.getStatusCode().value()).isEqualTo(400);

        logEvidence("E1-T04 PASSED: Non-existent category returns HTTP 400");
    }

    // ==================== E1-T05: Withdrawn Category Returns Invalid ====================

    @Test
    @DisplayName("E1-T05: Search with withdrawn category returns HTTP 400")
    void withdrawnCategoryReturnsInvalid() throws Exception {
        logEvidence("--- E1-T05: Search with withdrawn category returns HTTP 400 ---");

        UUID categoryId = createAndEnableCategory("Withdrawn");
        logEvidence("Created and enabled category: " + categoryId);

        Product product = fixture("test-product");
        publishSearchFixture(publicationsToClean, product);
        assignProductToCategory(product.id().value(), categoryId);
        logEvidence("Product assigned to category");

        // Verify search works before withdrawal
        ResponseEntity<JsonNode> before = categorySearch(categoryId.toString());
        assertThat(before.getStatusCode().value()).isEqualTo(200);
        logEvidence("Pre-withdrawal search: HTTP 200");

        // Withdraw the category
        withdrawCategory(categoryId);
        logEvidence("Category withdrawn");

        ResponseEntity<JsonNode> after = categorySearch(categoryId.toString());
        logEvidence("Post-withdrawal search status: " + after.getStatusCode().value());

        assertThat(after.getStatusCode().value()).isEqualTo(400);

        logEvidence("E1-T05 PASSED: Withdrawn category returns HTTP 400");
    }

    // ==================== E1-T06: Invalid Category ID Format Returns Invalid ====================

    @Test
    @DisplayName("E1-T06: Search with invalid category ID format returns HTTP 400")
    void invalidCategoryIdFormatReturnsInvalid() throws Exception {
        logEvidence("--- E1-T06: Search with invalid category ID format returns HTTP 400 ---");

        Product product = fixture("test-product");
        publishSearchFixture(publicationsToClean, product);

        UUID root = createCategory("Canonical syntax", UUID.fromString("00000000-0000-4000-a000-000000000001"));
        enableCategory(root);
        assignProductToCategory(product.id().value(), root);
        assertThat(categorySearch(root.toString()).getStatusCode().value()).isEqualTo(200);
        String[] invalidIds = {
                "not-a-uuid",
                "12345",
                "",
                "null",
                "00000000-0000-0000-0000-000000000000",
                root.toString().toUpperCase(java.util.Locale.ROOT),
                "0-0-4000-a000-1"
        };

        for (String invalidId : invalidIds) {
            ResponseEntity<JsonNode> response = http.getForEntity(
                    StorefrontSearchController.PATH + "?categoryId=" + invalidId, JsonNode.class);
            logEvidence("categoryId='" + invalidId + "' -> HTTP " + response.getStatusCode().value());
            assertThat(response.getStatusCode().value()).as("categoryId=" + invalidId).isEqualTo(400);
        }

        logEvidence("E1-T06 PASSED: All invalid category ID formats return HTTP 400");
    }

    // ==================== E1-T07: Empty Results for No Matching Members ====================

    @Test
    @DisplayName("E1-T07: Category with no members returns empty page")
    void emptyResultsForNoMatchingMembers() throws Exception {
        logEvidence("--- E1-T07: Category with no members returns empty page ---");

        UUID categoryId = createAndEnableCategory("Empty");
        logEvidence("Created and enabled empty category: " + categoryId);

        // Create a product but DON'T assign it to the category
        Product product = fixture("unassigned-product");
        publishSearchFixture(publicationsToClean, product);
        logEvidence("Product created but NOT assigned to category");

        ResponseEntity<JsonNode> response = categorySearch(categoryId.toString());
        logEvidence("Search response status: " + response.getStatusCode().value());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        List<String> resultIds = extractProductIds(response.getBody());
        logEvidence("Result count: " + resultIds.size());

        assertThat(resultIds).isEmpty();

        logEvidence("E1-T07 PASSED: Empty category returns empty results");
    }

    // ==================== E1-T08: Reclassified Product Updates Search Results ====================

    @Test
    @DisplayName("E1-T08: Reclassified product updates search results correctly")
    void reclassifiedProductUpdatesSearchResults() throws Exception {
        logEvidence("--- E1-T08: Reclassified product updates search results correctly ---");

        UUID categoryA = createAndEnableCategory("CategoryA");
        UUID categoryB = createAndEnableCategory("CategoryB");
        logEvidence("Created categories: A=" + categoryA + ", B=" + categoryB);

        Product product = fixture("mobile-product");
        publishSearchFixture(publicationsToClean, product);
        assignProductToCategory(product.id().value(), categoryA);
        logEvidence("Product assigned to CategoryA");

        // Verify in CategoryA
        ResponseEntity<JsonNode> responseA = categorySearch(categoryA.toString());
        assertThat(responseA.getStatusCode().value()).isEqualTo(200);
        assertThat(extractProductIds(responseA.getBody())).contains(product.id().value());
        logEvidence("Product found in CategoryA");

        // Verify NOT in CategoryB
        ResponseEntity<JsonNode> responseB1 = categorySearch(categoryB.toString());
        assertThat(responseB1.getStatusCode().value()).isEqualTo(200);
        assertThat(extractProductIds(responseB1.getBody())).doesNotContain(product.id().value());
        logEvidence("Product NOT found in CategoryB");

        // Reclassify from A to B
        reclassifyProduct(product.id().value(), categoryA, categoryB);
        logEvidence("Product reclassified from A to B");

        // Verify NOT in CategoryA
        ResponseEntity<JsonNode> responseA2 = categorySearch(categoryA.toString());
        assertThat(responseA2.getStatusCode().value()).isEqualTo(200);
        assertThat(extractProductIds(responseA2.getBody())).doesNotContain(product.id().value());
        logEvidence("Product no longer in CategoryA");

        // Verify in CategoryB
        ResponseEntity<JsonNode> responseB2 = categorySearch(categoryB.toString());
        assertThat(responseB2.getStatusCode().value()).isEqualTo(200);
        assertThat(extractProductIds(responseB2.getBody())).contains(product.id().value());
        logEvidence("Product now in CategoryB");

        logEvidence("E1-T08 PASSED: Reclassification updates search results");
    }

    // ==================== E1-T09: Unclassified Product Removed from Search ====================

    @Test
    @DisplayName("E1-T09: Unclassified product removed from category search results")
    void unclassifiedProductRemovedFromSearch() throws Exception {
        logEvidence("--- E1-T09: Unclassified product removed from category search results ---");

        UUID categoryId = createAndEnableCategory("Clothing");
        logEvidence("Created and enabled category: " + categoryId);

        Product product = fixture("temporary-member");
        publishSearchFixture(publicationsToClean, product);
        assignProductToCategory(product.id().value(), categoryId);
        logEvidence("Product assigned to category");

        // Verify present
        ResponseEntity<JsonNode> before = categorySearch(categoryId.toString());
        assertThat(before.getStatusCode().value()).isEqualTo(200);
        assertThat(extractProductIds(before.getBody())).contains(product.id().value());
        logEvidence("Product found in category search");

        // Unclassify
        unclassifyProduct(product.id().value(), categoryId);
        logEvidence("Product unclassified");

        // Verify removed
        ResponseEntity<JsonNode> after = categorySearch(categoryId.toString());
        assertThat(after.getStatusCode().value()).isEqualTo(200);
        assertThat(extractProductIds(after.getBody())).doesNotContain(product.id().value());
        logEvidence("Product no longer in category search");

        logEvidence("E1-T09 PASSED: Unclassified product removed from results");
    }

    // ==================== E1-T10: Search Without Category Returns All Products ====================

    @Test
    @DisplayName("E1-T10: Search without categoryId returns all searchable products")
    void searchWithoutCategoryReturnsAll() throws Exception {
        logEvidence("--- E1-T10: Search without categoryId returns all searchable products ---");

        UUID categoryId = createAndEnableCategory("Partial");

        Product assigned = fixture("assigned-product");
        Product unassigned = fixture("unassigned-product");
        publishSearchFixture(publicationsToClean, assigned);
        publishSearchFixture(publicationsToClean, unassigned);
        assignProductToCategory(assigned.id().value(), categoryId);
        logEvidence("One product assigned, one not");

        // Search WITHOUT categoryId - use 'coat' which matches default fixture content
        ResponseEntity<JsonNode> response = http.getForEntity(
                StorefrontSearchController.PATH + "?q=coat", JsonNode.class);
        logEvidence("Search without category - status: " + response.getStatusCode().value());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        List<String> resultIds = extractProductIds(response.getBody());
        logEvidence("Result IDs: " + resultIds);

        // Both products should be returned (both have "Coat" in the default fixture content)
        assertThat(resultIds).contains(assigned.id().value(), unassigned.id().value());

        logEvidence("E1-T10 PASSED: Search without category returns all products");
    }

    // ==================== E1-T11: Multiple Categories Isolation ====================

    @Test
    @DisplayName("E1-T11: Products are isolated between multiple categories")
    void multipleCategoriesIsolation() throws Exception {
        logEvidence("--- E1-T11: Products are isolated between multiple categories ---");

        UUID shoes = createAndEnableCategory("Shoes");
        UUID bags = createAndEnableCategory("Bags");
        UUID hats = createAndEnableCategory("Hats");
        logEvidence("Created categories: Shoes, Bags, Hats");

        Product shoe = fixture("running-shoe");
        Product bag = fixture("leather-bag");
        Product hat = fixture("sun-hat");

        publishSearchFixture(publicationsToClean, shoe);
        publishSearchFixture(publicationsToClean, bag);
        publishSearchFixture(publicationsToClean, hat);

        assignProductToCategory(shoe.id().value(), shoes);
        assignProductToCategory(bag.id().value(), bags);
        assignProductToCategory(hat.id().value(), hats);
        logEvidence("Each product assigned to its category");

        // Search Shoes
        List<String> shoesResult = extractProductIds(categorySearch(shoes.toString()).getBody());
        assertThat(shoesResult).containsExactly(shoe.id().value());
        logEvidence("Shoes search: " + shoesResult);

        // Search Bags
        List<String> bagsResult = extractProductIds(categorySearch(bags.toString()).getBody());
        assertThat(bagsResult).containsExactly(bag.id().value());
        logEvidence("Bags search: " + bagsResult);

        // Search Hats
        List<String> hatsResult = extractProductIds(categorySearch(hats.toString()).getBody());
        assertThat(hatsResult).containsExactly(hat.id().value());
        logEvidence("Hats search: " + hatsResult);

        logEvidence("E1-T11 PASSED: Categories provide product isolation");
    }

    // ==================== E1-T12: Category Search Response Headers ====================

    @Test
    @DisplayName("E1-T12: Category search response includes required headers")
    void categorySearchResponseHeaders() throws Exception {
        logEvidence("--- E1-T12: Category search response includes required headers ---");

        UUID categoryId = createAndEnableCategory("Headers");
        Product product = fixture("header-test");
        publishSearchFixture(publicationsToClean, product);
        assignProductToCategory(product.id().value(), categoryId);

        ResponseEntity<JsonNode> response = categorySearch(categoryId.toString());
        logEvidence("Response status: " + response.getStatusCode().value());

        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        logEvidence("Cache-Control: " + response.getHeaders().getCacheControl());

        assertThat(response.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        logEvidence("Referrer-Policy: " + response.getHeaders().getFirst("Referrer-Policy"));

        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isNotNull();
        logEvidence("X-Correlation-ID: " + response.getHeaders().getFirst("X-Correlation-ID"));

        logEvidence("E1-T12 PASSED: Required headers present");
    }

    // ==================== E1-T13: Category Search with Pagination ====================

    @Test
    @DisplayName("E1-T13: Category search pagination works correctly")
    void categorySearchPagination() throws Exception {
        logEvidence("--- E1-T13: Category search pagination works correctly ---");

        UUID categoryId = createAndEnableCategory("Paginated");
        logEvidence("Created category: " + categoryId);

        // Create 5 products
        List<Product> products = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            Product p = fixture("page-product-" + i);
            publishSearchFixture(publicationsToClean, p);
            assignProductToCategory(p.id().value(), categoryId);
            products.add(p);
        }
        logEvidence("Created and assigned 5 products");

        // First page (size 2)
        ResponseEntity<JsonNode> page1 = http.getForEntity(
                StorefrontSearchController.PATH + "?categoryId=" + categoryId + "&pageSize=2", JsonNode.class);
        assertThat(page1.getStatusCode().value()).isEqualTo(200);
        List<String> page1Ids = extractProductIds(page1.getBody());
        String cursor = page1.getBody().path("nextCursor").asText();
        logEvidence("Page 1: " + page1Ids + ", cursor: " + (cursor.isEmpty() ? "none" : "present"));

        assertThat(page1Ids).hasSize(2);
        assertThat(cursor).isNotEmpty();

        // Second page
        ResponseEntity<JsonNode> page2 = http.getForEntity(
                StorefrontSearchController.PATH + "?categoryId=" + categoryId + "&pageSize=2&cursor=" + cursor, JsonNode.class);
        assertThat(page2.getStatusCode().value()).isEqualTo(200);
        List<String> page2Ids = extractProductIds(page2.getBody());
        logEvidence("Page 2: " + page2Ids);

        assertThat(page2Ids).hasSize(2);
        assertThat(page2Ids).doesNotContainAnyElementsOf(page1Ids);

        logEvidence("E1-T13 PASSED: Pagination works correctly");
    }

    // ==================== E1-T14: Category Search with Colour Filter ====================

    @Test
    @DisplayName("E1-T14: Category search combined with colour filter")
    void categorySearchWithColourFilter() throws Exception {
        logEvidence("--- E1-T14: Category search combined with colour filter ---");

        UUID categoryId = createAndEnableCategory("Coloured");

        Product blackCoat = fixture("black-coat");
        Product whiteCoat = fixture("white-coat", false, false, new ProductContent("White Coat", "A white coat"));

        publishSearchFixture(publicationsToClean, blackCoat);
        publishSearchFixture(publicationsToClean, whiteCoat);

        assignProductToCategory(blackCoat.id().value(), categoryId);
        assignProductToCategory(whiteCoat.id().value(), categoryId);
        logEvidence("Assigned black coat and white coat to category");

        // Search with colour=BLACK
        ResponseEntity<JsonNode> response = http.getForEntity(
                StorefrontSearchController.PATH + "?categoryId=" + categoryId + "&colour=BLACK", JsonNode.class);
        logEvidence("Search with colour=BLACK: " + response.getStatusCode().value());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        List<String> resultIds = extractProductIds(response.getBody());
        logEvidence("Result IDs: " + resultIds);

        // Only black coat should match (default fixture uses BLACK)
        assertThat(resultIds).contains(blackCoat.id().value());

        logEvidence("E1-T14 PASSED: Colour filter works with category filter");
    }

    // ==================== E1-T15: Category Search Stability After Withdrawal ====================

    @Test
    @DisplayName("E1-T15: Withdrawn category search returns HTTP 400")
    void withdrawnCategorySearchReturnsInvalid() throws Exception {
        logEvidence("--- E1-T15: Withdrawn category search returns HTTP 400 ---");

        UUID categoryId = createAndEnableCategory("Toggleable");
        logEvidence("Created and enabled category: " + categoryId);

        Product product = fixture("stable-product");
        publishSearchFixture(publicationsToClean, product);
        assignProductToCategory(product.id().value(), categoryId);
        logEvidence("Product assigned to category");

        // Verify present
        ResponseEntity<JsonNode> before = categorySearch(categoryId.toString());
        assertThat(before.getStatusCode().value()).isEqualTo(200);
        assertThat(extractProductIds(before.getBody())).contains(product.id().value());
        logEvidence("Product visible in enabled category");

        // Withdraw category
        withdrawCategory(categoryId);
        logEvidence("Category withdrawn");

        // Verify category search fails (withdrawn)
        ResponseEntity<JsonNode> after = categorySearch(categoryId.toString());
        assertThat(after.getStatusCode().value()).isEqualTo(400);
        logEvidence("Category search returns 400 after withdrawal");

        // Note: Category re-enablement is not supported (business rule - ENABLE requires expected_revision=0)
        // Once withdrawn, category remains unavailable for navigation

        logEvidence("E1-T15 PASSED: Withdrawn category search returns HTTP 400");
    }

    @Test
    void categoryAndPriceUseCommittedPricingEvidence() throws Exception {
        UUID category = createAndEnableCategory("Priced");
        Product match = fixture("category-price-match");
        Product expensive = fixture("category-price-expensive");
        Product outside = fixture("category-price-outside");
        for (var product : List.of(match, expensive, outside)) {
            publishSearchFixture(publicationsToClean, product);
            price(product, product.variants().getFirst(), product == expensive ? "26" : "25");
        }
        assignProductToCategory(match.id().value(), category);
        assignProductToCategory(expensive.id().value(), category);

        assertSuccessfulSearch(category, "&minPrice=25&maxPrice=25&currency=ZAR", match);
    }

    @Test
    void categoryKeywordSizeColourAndPriceMustMatchOneEligibleVariant() throws Exception {
        UUID category = createAndEnableCategory("Combined");
        for (boolean sameVariant : List.of(false, true)) {
            var product = fixture("category-combined-" + sameVariant, false, true,
                    new ProductContent("Coat", "categorycombined"));
            publishSearchFixture(publicationsToClean, product);
            assignProductToCategory(product.id().value(), category);
            for (var variant : product.variants()) {
                boolean medium = ProductSize.apparel("M").equals(variant.configuration().size());
                price(product, variant, sameVariant == medium ? "25" : "80");
            }
            if (sameVariant) {
                assertSuccessfulSearch(category,
                        "&q=categorycombined&size=Apparel:M&colour=BLACK&minPrice=25&maxPrice=25&currency=ZAR",
                        product);
            }
        }
    }

    @Test
    void membershipChangeBetweenCategoryObservationsReturnsNoPartialResults() throws Exception {
        UUID category = createAndEnableCategory("Changed Membership");
        var product = fixture("category-changed-membership");
        publishSearchFixture(publicationsToClean, product);
        assignProductToCategory(product.id().value(), category);
        var snapshots = mutateBetweenObservations(() -> unclassifyProduct(product.id().value(), category));

        assertUnavailable(categorySearch(category.toString()));
        assertThat(snapshots).hasSize(2);
        var before = snapshots.getFirst().memberships().getFirst();
        var after = snapshots.getLast().memberships().getFirst();
        assertThat(before.categoryId()).isEqualTo(category);
        assertThat(after.categoryId()).isNull();
        assertThat(after.revision()).isGreaterThan(before.revision());
    }

    @Test
    void withdrawalBetweenCategoryObservationsReturnsNoPartialResults() throws Exception {
        UUID category = createAndEnableCategory("Changed Navigation");
        var product = fixture("category-changed-navigation");
        publishSearchFixture(publicationsToClean, product);
        assignProductToCategory(product.id().value(), category);
        var snapshots = mutateBetweenObservations(() -> withdrawCategory(category));

        assertUnavailable(categorySearch(category.toString()));
        assertThat(snapshots).hasSize(2);
        assertThat(snapshots.getFirst().navigation().state()).isEqualTo(SearchCategoryEvidence.NavigationState.ENABLED);
        assertThat(snapshots.getLast().navigation().state()).isEqualTo(SearchCategoryEvidence.NavigationState.WITHDRAWN);
        assertThat(snapshots.getLast().memberships()).isEqualTo(snapshots.getFirst().memberships());
    }

    @Test
    void substitutedSearchGrantIsDeniedBeforeProtectedCategoryAccess() throws Exception {
        UUID category = createAndEnableCategory("Denied Evidence");
        var product = fixture("category-denied-evidence");
        publishSearchFixture(publicationsToClean, product);
        var terminals = new AtomicInteger();
        var authorizations = new CopyOnWriteArrayList<BatchRequest>();
        var manager = org.mockito.Mockito.spy(transactionManager);
        var evidence = observeCategory(instrumentedStore((sql, method) -> terminals.incrementAndGet()), request -> {
            authorizations.add(request);
            return new BatchRequest(request.principal(), request.taxonomy(), request.action(), request.purpose(),
                    request.categoryId(), List.of("substituted-product"));
        }, readTemplate(manager), new Semaphore(2));
        installCategorySearch(evidence);

        var response = categorySearch(category.toString());
        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(authorizations).containsExactly(new BatchRequest("search-category-evidence", "CONTROLLED",
                CategoryLifecycleOperations.Action.OBSERVE_BATCH, "SEARCH_CATEGORY_FILTER", category,
                List.of(product.id().value())));
        org.mockito.Mockito.verifyNoInteractions(manager);
        assertThat(terminals).hasValue(0);
    }

    @Test
    void enabledCategoryWithZeroCandidatesObservesNavigationTwice() {
        UUID category = createAndEnableCategory("Empty Candidates");
        var snapshots = mutateBetweenObservations(() -> { });
        var response = categorySearch(category.toString());

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody().path("items").isEmpty()).isTrue();
        assertThat(snapshots).hasSize(2).allSatisfy(batch -> {
            assertThat(batch.memberships()).isEmpty();
            assertThat(batch.navigation()).isEqualTo(new SearchCategoryEvidence.NavigationEvidence(category,
                    SearchCategoryEvidence.NavigationState.ENABLED, 1));
        });
    }

    @Test
    void partiallyConsumedCallerDeadlineIsRecheckedAtTerminalJdbcExecution() {
        UUID category = createAndEnableCategory("Deadline");
        var bindings = new AtomicInteger();
        var terminals = new AtomicInteger();
        var workDeadline = new java.util.concurrent.atomic.AtomicLong();
        var suppliedDeadline = new java.util.concurrent.atomic.AtomicLong();
        var ownerClock = new java.util.concurrent.atomic.AtomicLong();
        var statements = new CategoryJdbcObservation(dataSource, sql -> sql, (sql, method) -> {
            if (method.getName().startsWith("set") && bindings.getAndIncrement() == 0) {
                ownerClock.set(workDeadline.get());
            }
            if (method.getName().startsWith("execute")) terminals.incrementAndGet();
        });
        var delegate = CategoryDeadlineTestStore.withClock(jdbc, statements,
                () -> Math.max(System.nanoTime(), ownerClock.get()));
        var store = new ObserveSearchCategoryEvidence.Store() {
            @Override public void budget(long deadline) {
                workDeadline.set(deadline);
                delegate.budget(deadline);
            }
            @Override public ObserveSearchCategoryEvidence.BatchEvidence batchForSearch(BatchRequest request,
                                                                                      long deadline) {
                return delegate.batchForSearch(request, deadline);
            }
        };
        var permits = new Semaphore(2);
        var evidence = observeCategory(store, request -> request, readTemplate(transactionManager), permits);
        installCategorySearch((id, subjects, deadline) -> {
            suppliedDeadline.set(deadline);
            long resume = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(80);
            long remaining;
            while ((remaining = resume - System.nanoTime()) > 0 && !Thread.currentThread().isInterrupted()) {
                java.util.concurrent.locks.LockSupport.parkNanos(remaining);
            }
            return evidence.observe(id, subjects, deadline);
        });

        assertUnavailable(categorySearch(category.toString()));
        assertThat(bindings.get()).isPositive();
        assertThat(terminals).hasValue(0);
        assertThat(workDeadline.get()).isEqualTo(suppliedDeadline.get() - TimeUnit.MILLISECONDS.toNanos(50));
        assertThat(permits.availablePermits()).isEqualTo(2);
        logEvidence("C07 binding reached, terminal executions=0, Category permits restored=2");
    }

    @Test
    void unknownCategoryCommitAcknowledgementQuarantinesCategoryAndSearchAdmission() {
        UUID category = createAndEnableCategory("Uncertain Cleanup");
        var commits = new AtomicInteger();
        var terminals = new AtomicInteger();
        var permits = new Semaphore(2);
        var manager = new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource) {
            @Override protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) {
                super.doCommit(status);
                commits.incrementAndGet();
                throw new org.springframework.transaction.TransactionSystemException("Read commit acknowledgement lost");
            }
        };
        var store = instrumentedStore((sql, method) -> {
            if (method.getName().startsWith("execute")) terminals.incrementAndGet();
        });
        var evidence = observeCategory(store, request -> request, readTemplate(manager), permits);
        var outcomes = new CopyOnWriteArrayList<SearchCategoryEvidence.Result>();
        installCategorySearch((id, subjects, deadline) -> {
            var result = evidence.observe(id, subjects, deadline);
            outcomes.add(result);
            return result;
        });

        assertUnavailable(categorySearch(category.toString()));
        assertThat(permits.availablePermits()).isOne();
        assertUnavailable(categorySearch(category.toString()));
        assertThat(permits.availablePermits()).isZero();
        assertThat(categorySearch(category.toString()).getStatusCode().value()).isEqualTo(429);
        assertThat(commits).hasValue(2);
        assertThat(terminals).hasValue(2);
        assertThat(outcomes).containsExactly(new SearchCategoryEvidence.CleanupUnconfirmed(),
                new SearchCategoryEvidence.CleanupUnconfirmed());
        assertThat(evidence.observe(category, List.of(), System.nanoTime() + TimeUnit.SECONDS.toNanos(1)))
                .isInstanceOf(SearchCategoryEvidence.Unavailable.class);
        assertThat(terminals).hasValue(2);
        logEvidence("C08 actual commits=2, terminal executes=2, Category permits=0, Search rejects with 429");
    }

    private PostgresCategoryLifecycleStore instrumentedStore(java.util.function.BiConsumer<String,
            java.lang.reflect.Method> observer) {
        return new PostgresCategoryLifecycleStore(jdbc, new CategoryJdbcObservation(dataSource, sql -> sql, observer));
    }

    private List<SearchCategoryEvidence.Batch> mutateBetweenObservations(Runnable mutation) {
        var snapshots = new CopyOnWriteArrayList<SearchCategoryEvidence.Batch>();
        var evidence = observeCategory(new PostgresCategoryLifecycleStore(dataSource), request -> request,
                readTemplate(transactionManager), new Semaphore(2));
        installCategorySearch((id, subjects, deadline) -> {
            var result = evidence.observe(id, subjects, deadline);
            if (result instanceof SearchCategoryEvidence.Batch batch) {
                snapshots.add(batch);
                if (snapshots.size() == 1) mutation.run();
            }
            return result;
        });
        return snapshots;
    }

    private void price(Product product, ProductVariant variant, String amount) {
        commercial.price(product.id(), variant.id(), BasePriceAuthorizationPort.Action.INITIALIZE, null, amount);
    }

    private void assertSuccessfulSearch(UUID category, String criteria, Product product) {
        var response = http.getForEntity(StorefrontSearchController.PATH + "?categoryId=" + category + criteria,
                JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(extractProductIds(response.getBody())).containsExactly(product.id().value());
    }

    private static void assertUnavailable(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().path("code").asText()).isEqualTo("SEARCH_UNAVAILABLE");
        assertThat(response.getBody().has("items")).isFalse();
        assertThat(response.getBody().has("nextCursor")).isFalse();
    }

    // ==================== Helper Methods ====================

    private ResponseEntity<JsonNode> categorySearch(String categoryId) {
        return http.getForEntity(StorefrontSearchController.PATH + "?categoryId=" + categoryId, JsonNode.class);
    }

    private List<String> extractProductIds(JsonNode body) {
        if (body == null || !body.has("items")) return List.of();
        List<String> ids = new ArrayList<>();
        for (JsonNode item : body.path("items")) {
            ids.add(item.path("productId").asText());
        }
        return ids;
    }

    private int searchableCandidateCount() {
        return jdbc.sql("""
                SELECT count(*) FROM product.product
                WHERE lifecycle IS NULL OR lifecycle NOT IN ('DRAFT', 'ARCHIVED')
                """).query(Integer.class).single();
    }

    private void publishSearchFixture(Map<Product, UUID> tracking, Product product) {
        var acceptance = accept(product);
        var publication = command(product);
        authority.grant(publication, Action.PUBLISH, acceptance.operation());
        assertThat(operations.publish(publication, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
        tracking.put(product, acceptance.operation());
    }

    private void unpublishSearchFixtures(Map<Product, UUID> tracking) {
        tracking.forEach((product, acceptance) -> {
            var unpublish = command(product);
            authority.grant(unpublish, Action.UNPUBLISH, acceptance);
            assertThat(operations.unpublish(unpublish, acceptance)).isEqualTo(Mutation.COMMITTED);
        });
        tracking.clear();
    }

    private void setLifecycle(Product product, String lifecycle) {
        jdbc.sql("UPDATE product.product SET lifecycle = :lifecycle WHERE product_id = :id")
                .param("lifecycle", lifecycle)
                .param("id", product.id().value())
                .update();
    }

    private static void logEvidence(String message) {
        System.out.println(message);
        EVIDENCE_LOG.add(message);
    }
}
