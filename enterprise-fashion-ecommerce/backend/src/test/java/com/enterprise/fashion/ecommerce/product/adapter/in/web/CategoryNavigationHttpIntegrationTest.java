package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.enterprise.fashion.ecommerce.EnterpriseFashionEcommerceApplication;
import com.enterprise.fashion.ecommerce.category.adapter.in.web.StorefrontCategoryNavigation;
import com.enterprise.fashion.ecommerce.category.adapter.out.persistence.PostgresCategoryLifecycleStore;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Action;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Authority;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations.Scope;
import com.enterprise.fashion.ecommerce.category.qualification.CategoryJdbcObservation;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.ControlledComposition;
import com.fasterxml.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@Testcontainers
@SpringBootTest(classes = {EnterpriseFashionEcommerceApplication.class, ControlledComposition.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"product.catalogue.cursor-secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                "server.address=127.0.0.1", "spring.mvc.log-request-details=false",
                "server.tomcat.accesslog.enabled=false"})
class CategoryNavigationHttpIntegrationTest extends ControlledPublicationFixture {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:18");

    private static final Scope EXACT = new Scope("search-category-navigation", "CONTROLLED", Action.OBSERVE_ROOTS,
            null, null, null, null, 0, "SEARCH_CATEGORY_SELECTOR");

    @Autowired
    private DataSource source;

    private final List<UUID> enabled = new ArrayList<>();
    private final AtomicInteger terminalQueries = new AtomicInteger();

    @AfterEach
    void retireFixtureNavigation() {
        cleanupFixture.removeNavigation();
        enabled.forEach(this::withdrawCategory);
    }

    @Test
    void returnsOnlyEnabledRootsIncludingEmptyRootsInCanonicalOrder() {
        UUID zulu = enable("Zulu empty");
        UUID alpha = enable("Alpha empty");
        createCategory("Hidden fixture");
        UUID withdrawn = createAndEnableCategory("Withdrawn fixture");
        withdrawCategory(withdrawn);
        install(allowed(), sql -> sql);
        var response = get();
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertSafeHeaders(response);
        assertThat(response.getBody()).isEqualTo(json.valueToTree(java.util.Map.of(
                "coverage", "COMPLETE", "items", List.of(java.util.Map.of(
                        "categoryId", alpha, "label", "Alpha empty"), java.util.Map.of(
                        "categoryId", zulu, "label", "Zulu empty")))));
        assertThat(terminalQueries).hasValue(1);
        System.out.println("E3HTTP\tB01–B05\t200\t2\tcanonical order; exact IDs; empty roots; hidden and withdrawn excluded");
    }

    @Test
    void distinguishesValidEmptyNavigationFromUnavailable() {
        install(allowed(), sql -> sql);
        var response = get();
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertSafeHeaders(response);
        assertThat(response.getBody()).isEqualTo(json.valueToTree(java.util.Map.of(
                "coverage", "COMPLETE", "items", List.of())));
        assertThat(terminalQueries).hasValue(1);
        System.out.println("E3HTTP\tB06\t200\t0\tcomplete empty snapshot");
    }

    @Test
    void substitutedNavigationAuthorityIsDeniedBeforeOwnerTransaction() {
        enable("Denied fixture");
        var checks = new AtomicInteger();
        install(scope -> {
            checks.incrementAndGet();
            assertThat(scope).isEqualTo(EXACT);
            return new Scope(scope.principal(), scope.taxonomy(), scope.action(),
                    null, null, null, null, 0, "UNRELATED_SCOPE");
        }, sql -> sql);
        assertUnavailable(get());
        assertThat(checks).hasValue(1);
        assertThat(terminalQueries).hasValue(0);
        System.out.println("E3AUTH\tB07\t1\t0\t503\tsubstituted exact purpose");
    }

    @Test
    void malformedCommittedProjectionFailsClosedWithoutPartialResults() {
        enable("Alpha consistent");
        enable("Zulu inconsistent");
        install(allowed(), sql -> sql.replace("c.display_label, c.comparison_key",
                "c.display_label, CASE WHEN c.display_label = 'Zulu inconsistent' THEN 'invalid' ELSE c.comparison_key END"));
        assertUnavailable(get());
        assertThat(terminalQueries).hasValue(1);
        System.out.println("E3HTTP\tB08\t503\t0\tcontradictory owner projection withheld");
    }

    @Test
    void acceptsOneHundredRootsAndRejectsOverflowWithoutPartialResults() {
        for (int index = 0; index < 100; index++) enable("Bounded %03d".formatted(index));
        install(allowed(), sql -> sql);
        var atLimit = get();
        assertThat(atLimit.getStatusCode().value()).isEqualTo(200);
        assertThat(atLimit.getBody().path("items").size()).isEqualTo(100);
        enable("Bounded overflow");
        assertUnavailable(get());
        assertThat(terminalQueries).hasValue(2);
        System.out.println("E3HTTP\tB09-overflow\t503\t0\t100 accepted; 101 sentinel withheld");
    }

    @Test
    void realPostgresLockDeadlineProducesUnavailableAndAllowsCleanRetry() throws Exception {
        enable("Lock fixture");
        install(allowed(), sql -> sql);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var transaction = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.sql("LOCK TABLE category.lifecycle_operation IN ACCESS EXCLUSIVE MODE").update();
                locked.countDown();
                await(release);
            }));
            try {
                assertThat(locked.await(3, TimeUnit.SECONDS)).isTrue();
                assertUnavailable(get());
                assertThat(terminalQueries).hasValue(1);
            } finally {
                release.countDown();
            }
            transaction.get(3, TimeUnit.SECONDS);
        }
        assertThat(get().getStatusCode().value()).isEqualTo(200);
        assertThat(terminalQueries).hasValue(2);
        System.out.println("E3HTTP\tB09-lock\t503 then 200\t0 then 1\tPostgreSQL lock budget and clean retry");
    }

    private UUID enable(String label) {
        UUID id = createAndEnableCategory(label);
        enabled.add(id);
        return id;
    }

    private static Authority allowed() {
        return scope -> EXACT.equals(scope) ? scope : null;
    }

    private void install(Authority authority, java.util.function.UnaryOperator<String> sqlProjection) {
        var statements = new CategoryJdbcObservation(source, sqlProjection, (sql, method) -> {
            if (method.getName().equals("executeQuery")) terminalQueries.incrementAndGet();
        });
        var store = new PostgresCategoryLifecycleStore(jdbc, statements);
        cleanupFixture.installNavigation(new StorefrontCategoryNavigation(categoryOperations(store, authority)));
    }

    private ResponseEntity<JsonNode> get() {
        return http.getForEntity(StorefrontCategoryNavigation.PATH, JsonNode.class);
    }

    private void assertUnavailable(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertSafeHeaders(response);
        assertThat(response.getBody()).isEqualTo(json.valueToTree(java.util.Map.of(
                "type", "about:blank", "title", "Service Unavailable", "status", 503, "code",
                "CATEGORY_NAVIGATION_UNAVAILABLE", "correlationId", response.getHeaders().getFirst("X-Correlation-ID"))));
    }

    private static void assertSafeHeaders(ResponseEntity<JsonNode> response) {
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(response.getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
        assertThat(response.getHeaders().getFirst("Set-Cookie")).isNull();
    }
}
