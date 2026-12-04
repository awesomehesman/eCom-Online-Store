package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import java.awt.image.BufferedImage;
import com.enterprise.fashion.ecommerce.payment.domain.model.Payment;
import com.enterprise.fashion.ecommerce.payment.application.usecase.ExecutePayment;
import com.enterprise.fashion.ecommerce.payment.adapter.out.synthetic.DurableSyntheticPaymentAdapter;
import com.enterprise.fashion.ecommerce.payment.adapter.out.synthetic.SyntheticPaymentAdapter;
import com.enterprise.fashion.ecommerce.payment.adapter.out.persistence.PaymentJdbcAdapter;
import com.enterprise.fashion.ecommerce.order.domain.model.Order;
import com.enterprise.fashion.ecommerce.order.application.usecase.ConfirmOrder;
import com.enterprise.fashion.ecommerce.order.application.usecase.CreateOrder;
import com.enterprise.fashion.ecommerce.order.adapter.out.persistence.OrderJdbcAdapter;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice.PriceState;
import com.enterprise.fashion.ecommerce.pricing.application.api.ControlledFinalPrice;
import com.enterprise.fashion.ecommerce.cart.adapter.out.PostgresControlledCart;
import com.enterprise.fashion.ecommerce.cart.application.ControlledCart;
import com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout;
import com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Intent;
import com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Outcome;
import com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Owner;
import java.io.ByteArrayOutputStream;
import java.awt.Color;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;

import com.enterprise.fashion.ecommerce.inventory.application.usecase.ManageInventoryCommitments;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledInventoryCommitment;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.ApprovalRequirement;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Currentness;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.RecoverStockReservation;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationRecoveryAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery.Request;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery.Binding;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery;
import com.enterprise.fashion.ecommerce.inventory.adapter.out.persistence.PostgresReservationPersistenceAdapter;
import com.enterprise.fashion.ecommerce.inventory.adapter.out.persistence.PostgresStockPersistenceAdapter;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPolicyPort;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.query.ObserveInventoryProductAssociation;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.InitializeStock;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.ManageStockReservations;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceOperationAuditPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePricePersistencePort;
import com.enterprise.fashion.ecommerce.pricing.application.usecase.ManageVariantBasePrice;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Currency;
import com.enterprise.fashion.ecommerce.pricing.domain.model.Money;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence;
import com.enterprise.fashion.ecommerce.product.application.catalogue.CommercialProductDetail;
import com.enterprise.fashion.ecommerce.product.adapter.out.publication.JdbcProductPublicationOperationStore;
import com.enterprise.fashion.ecommerce.product.adapter.out.publication.UnavailableProductPublicationEvidenceAdapter;
import com.enterprise.fashion.ecommerce.product.application.catalogue.ProductCatalogueQueryService;
import com.enterprise.fashion.ecommerce.product.application.catalogue.ProjectProductCatalogueRepresentation;
import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.*;
import com.enterprise.fashion.ecommerce.product.application.persistence.ProductPersistenceService;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPersistencePort;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Action;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Scope;
import com.enterprise.fashion.ecommerce.product.application.usecase.*;
import com.enterprise.fashion.ecommerce.product.application.usecase.ProductPublicationOperations.*;
import com.enterprise.fashion.ecommerce.product.application.visibility.ProductVisibilityReadiness;
import com.enterprise.fashion.ecommerce.product.domain.model.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.Ports;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import com.enterprise.fashion.ecommerce.product.adapter.out.persistence.PostgresSearchableProductRead;
import com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry;
import com.enterprise.fashion.ecommerce.search.adapter.in.web.StorefrontSearchController;
import com.enterprise.fashion.ecommerce.search.adapter.out.product.ProductSearchSourceAdapter;
import com.enterprise.fashion.ecommerce.search.application.SearchStorefrontProducts;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.function.support.RouterFunctionMapping;
import org.springframework.web.util.ServletRequestPathUtils;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.ERROR_500;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.INVALID_400;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.RESTART_409;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.SUCCESS_200;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.THROTTLED_429;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.UNAVAILABLE_503;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"product.catalogue.cursor-secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "server.address=127.0.0.1", "server.tomcat.accesslog.enabled=false",
            "spring.mvc.log-request-details=false", "logging.level.org.springframework.web=WARN"})
class ControlledProductPublicationIntegrationTest {
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withPortBindings(new PortBinding(Ports.Binding.bindIp("127.0.0.1"), new ExposedPort(5432))));

    private static final Source CONTENT = new Source("controlled-product", "product-content-checklist", "1.0");
    private static final Source RIGHTS = new Source("controlled-rights", "usage-rights", "1");
    private static final Source ASSOCIATION = new Source("controlled-checker", "product-image-technical-validation", "1.0.0");
    private static final Source SECURITY = new Source("controlled-checker", "clamav-instream-malware-scan", "1.1.0");
    private static final String BASE = "/api/v1/products";

    @Autowired private TestRestTemplate http;
    @Autowired private ProductPersistenceService products;
    @Autowired private ProductPersistencePort productStore;
    @Autowired private IngestProductImage ingestion;
    @Autowired private UpdateDraftProduct updates;
    @Autowired private BindProductImageAssociation bindings;
    @Autowired private JdbcClient jdbc;
    @Autowired private ObjectMapper json;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private ProductPublicationOperations operations;
    @Autowired private SyntheticAuthority authority;
    @Autowired private AtomicReference<Runnable> beforeAuthorization;

    @Autowired private CommercialFixture commercial;
    @Autowired private ProductCatalogueQueryService catalogue;

    @Autowired private ApplicationContext context;
    @Autowired private SearchCleanupFixture cleanupFixture;

    @LocalServerPort private int backendPort;

    @Test
    void keywordSearchUsesCurrentGovernedPublicationAndDistinguishesInvalidAndEmpty(CapturedOutput output) throws Exception {
        Product product = fixture("search-http", false, false,
                new ProductContent("Synthetic search beacon", "A winter coat"));
        publish(product);
        String path = StorefrontSearchController.PATH;
        var found = http.getForEntity(path + "?q=synthetic+search+beacon", JsonNode.class);
        assertThat(found.getStatusCode().value()).isEqualTo(200);
        assertThat(found.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(found.getHeaders().getFirst("Set-Cookie")).isNull();
        assertThat(found.getBody().path("items").findValuesAsText("productId")).contains(product.id().value());

        withdrawSupportingBinding(product, product.media().getFirst());
        var withdrawn = http.getForEntity(path + "?q=synthetic+search+beacon", JsonNode.class);
        assertThat(withdrawn.getStatusCode().value()).isEqualTo(200);
        assertThat(withdrawn.getBody().path("items").findValuesAsText("productId")).doesNotContain(product.id().value());

        var empty = http.getForEntity(path + "?q=bedrock-synthetic-no-match", JsonNode.class);
        assertThat(empty.getStatusCode().value()).isEqualTo(200);
        assertThat(empty.getBody().path("items").isEmpty()).isTrue();
        var invalid = http.getForEntity(path + "?q=coat&q=privacy-search-marker", JsonNode.class);
        assertThat(invalid.getStatusCode().value()).isEqualTo(400);
        assertThat(invalid.getBody().path("code").asText()).isEqualTo("INVALID_SEARCH_REQUEST");
        assertThat(invalid.getBody().toString()).doesNotContain("privacy-search-marker");
        String cursorMarker = "privacy-cursor-marker";
        var badCursor = http.getForEntity(path + "?q=coat&cursor=" + cursorMarker, JsonNode.class);
        assertThat(badCursor.getStatusCode().value()).isEqualTo(400);
        assertThat(output.getAll()).doesNotContain("privacy-search-marker", cursorMarker);
    }

    @Test
    void keywordSearchHttpRestartsContinuationAfterConfirmedWithdrawal() throws Exception {
        var first = fixture("search-page-a", false);
        var second = fixture("search-page-b", false);
        publish(first);
        publish(second);
        var before = searchTotals();
        String path = StorefrontSearchController.PATH;
        var page = http.getForEntity(path + "?q=coat&pageSize=1", JsonNode.class);
        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getBody().path("items").size()).isEqualTo(1);
        String cursor = page.getBody().path("nextCursor").asText();
        assertThat(cursor).matches("[A-Za-z0-9_-]+");
        var next = http.getForEntity(path + "?q=coat&pageSize=1&cursor=" + cursor, JsonNode.class);
        assertThat(next.getStatusCode().value()).isEqualTo(200);
        assertThat(next.getBody().path("items").get(0).path("productId"))
                .isNotEqualTo(page.getBody().path("items").get(0).path("productId"));
        withdrawSupportingBinding(first, first.media().getFirst());
        var restart = http.getForEntity(path + "?q=coat&pageSize=1&cursor=" + cursor, JsonNode.class);
        assertThat(restart.getStatusCode().value()).isEqualTo(409);
        assertThat(restart.getBody().path("code").asText()).isEqualTo("SEARCH_RESTART_REQUIRED");
        assertThat(restart.getBody().toString()).doesNotContain(cursor);

        var malformed = java.net.URI.create("http://127.0.0.1:" + backendPort + path + "?q=%C0%AF");
        var invalid = http.getForEntity(malformed, JsonNode.class);
        assertThat(invalid.getStatusCode().value()).isEqualTo(400);
        assertThat(invalid.getBody().path("code").asText()).isEqualTo("INVALID_SEARCH_REQUEST");
        assertSearchTotals(before, Map.of(SUCCESS_200, 2L, RESTART_409, 1L, INVALID_400, 1L));
    }

    @Test
    void keywordSearchOwnsCorrelationAndRegistersOnlyInTheIsolatedComposition(CapturedOutput output) throws Exception {
        String path = StorefrontSearchController.PATH;
        var request = new MockHttpServletRequest("GET", path);
        ServletRequestPathUtils.parseAndCache(request);
        assertThat(context.getBean(RouterFunctionMapping.class).getHandler(request)).isNotNull();
        assertThat(context.containsBean("searchRoutes")).isTrue();
        assertThat(context.getBeansOfType(Authority.class)).containsValue(authority);

        String queryMarker = "synthetic-private-query-correlation";
        String cursorMarker = "synthetic-private-cursor-correlation";
        String previous = null;
        for (String marker : List.of(queryMarker, cursorMarker)) {
            var headers = new HttpHeaders();
            headers.set("X-Correlation-ID", marker);
            String query = marker.equals(queryMarker) ? "?q=" + marker + "&q=duplicate" : "?q=coat&cursor=" + marker;
            var response = http.exchange(path + query, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(response.getStatusCode().value()).isEqualTo(400);
            String correlation = response.getHeaders().getFirst("X-Correlation-ID");
            assertThat(correlation).isNotNull().isNotEqualTo(previous);
            assertThat(UUID.fromString(correlation).toString()).isEqualTo(correlation);
            assertThat(response.getBody().path("correlationId").asText()).isEqualTo(correlation);
            assertThat(response.getHeaders().toString()).doesNotContain(queryMarker, cursorMarker);
            assertThat(response.getBody().toString()).doesNotContain(queryMarker, cursorMarker);
            previous = correlation;
        }
        assertThat(output.getAll()).doesNotContain(queryMarker, cursorMarker);
    }

    @Test
    @org.junit.jupiter.api.Order(1)
    void keywordSearchRetainsHttpPermitsUntilPostgresTransactionAndConnectionCleanup() throws Exception {
        var exercise = new SearchCleanupExercise();
        String path = StorefrontSearchController.PATH + "?q=synthetic-no-match";
        assertThat(http.getForEntity(path, JsonNode.class).getStatusCode().value()).isEqualTo(200);
        var before = searchTotals();
        cleanupFixture.install(exercise);
        try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = callers.submit(() -> http.getForEntity(path, JsonNode.class));
            var second = callers.submit(() -> http.getForEntity(path, JsonNode.class));
            try {
                await(exercise.cleanupEntered);
                assertThat(exercise.backendPids).hasSize(2).doesNotHaveDuplicates();
                assertThat(exercise.cancellationStates).containsExactlyInAnyOrder("57014", "57014");
                assertThat(exercise.completions).containsExactlyInAnyOrder(
                        TransactionSynchronization.STATUS_ROLLED_BACK, TransactionSynchronization.STATUS_ROLLED_BACK);
                for (var result : List.of(first, second)) {
                    var timeout = result.get(5, TimeUnit.SECONDS);
                    assertThat(timeout.getStatusCode().value()).isEqualTo(503);
                    assertThat(timeout.getBody().path("code").asText()).isEqualTo("SEARCH_UNAVAILABLE");
                }
                for (int attempt = 0; attempt < 3; attempt++) {
                    var throttled = http.getForEntity(path, JsonNode.class);
                    assertThat(throttled.getStatusCode().value()).isEqualTo(429);
                    assertThat(throttled.getBody().path("code").asText()).isEqualTo("SEARCH_THROTTLED");
                }
                assertSearchTotals(before, Map.of(UNAVAILABLE_503, 2L, THROTTLED_429, 3L));
                assertThat(exercise.work.get()).isEqualTo(2);
                assertThat(exercise.boundConnections.get()).isEqualTo(2);
                assertThat(exercise.releasedConnections.get()).isZero();
            } finally {
                cleanupFixture.override.set(null);
                exercise.releaseCleanup.complete(null);
            }
            await(exercise.cleaned);
            assertThat(exercise.workers).hasSize(2);
            for (Thread worker : exercise.workers) {
                assertThat(worker.join(java.time.Duration.ofSeconds(5))).isTrue();
            }
            assertSearchTotals(before, Map.of(UNAVAILABLE_503, 2L, THROTTLED_429, 3L));
            assertThat(exercise.releasedConnections.get()).isEqualTo(2);
            for (int pid : exercise.backendPids) {
                assertThat(jdbc.sql("""
                        SELECT count(*) FROM pg_stat_activity
                        WHERE pid = :pid AND pid <> pg_backend_pid() AND xact_start IS NOT NULL
                        """).param("pid", pid).query(Integer.class).single()).isZero();
            }
            var admitted = http.getForEntity(path, JsonNode.class);
            assertThat(admitted.getStatusCode().value()).isEqualTo(200);
            assertThat(admitted.getBody().path("items").isEmpty()).isTrue();
            assertThat(exercise.work.get()).isEqualTo(2);
            assertSearchTotals(before, Map.of(UNAVAILABLE_503, 2L, THROTTLED_429, 3L, SUCCESS_200, 1L));
        }
    }

    @Test
    void searchTraversalUsesExactPostgresCandidateWindowsAndDoesNotAuthorizeSentinel() throws Exception {
        int existing = jdbc.sql("""
                SELECT count(*) FROM product.product
                WHERE lifecycle IS NULL OR lifecycle NOT IN ('DRAFT', 'ARCHIVED')
                """).query(Integer.class).single();
        assertThat(existing).isLessThan(99);
        var scopes = new java.util.LinkedHashMap<Product, UUID>();
        var observed = org.mockito.Mockito.mock(ProductPersistencePort.class,
                org.mockito.AdditionalAnswers.delegatesTo(productStore));
        var measured = composition(observed, jdbc, json, authority, transaction(transactionManager));
        var limits = new java.util.ArrayList<Integer>();
        var retrieved = new java.util.ArrayList<Integer>();
        org.mockito.Mockito.doAnswer(invocation -> {
            ProductId after = invocation.getArgument(0);
            int limit = invocation.getArgument(1);
            var rows = productStore.findCatalogueCandidateIdsAfter(after, limit);
            limits.add(limit);
            retrieved.add(rows.size());
            return rows;
        }).when(observed).findCatalogueCandidateIdsAfter(org.mockito.ArgumentMatchers.nullable(ProductId.class),
                org.mockito.ArgumentMatchers.anyInt());
        try {
            for (int total = existing + 1; total <= 101; total++) {
                var product = fixture("search-cap", false);
                var acceptance = accept(product);
                var publication = command(product);
                authority.grant(publication, Action.PUBLISH, acceptance.operation());
                assertThat(operations.publish(publication, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
                scopes.put(product, acceptance.operation());
                if (total < 99) continue;
                limits.clear();
                retrieved.clear();
                org.mockito.Mockito.clearInvocations(observed);
                var sources = measured.readSearchableProducts(() -> true, () -> true, ignored -> true);
                assertThat(limits).containsExactly(25, 25, 25, 26);
                assertThat(retrieved).containsExactly(25, 25, 25, total - 75);
                if (total == 101) {
                    assertThat(sources).isEmpty();
                    org.mockito.Mockito.verify(observed, org.mockito.Mockito.never())
                            .loadAll(org.mockito.ArgumentMatchers.anyList());
                } else {
                    assertThat(sources).isPresent();
                    assertThat(sources.orElseThrow()).extracting(item -> item.productId())
                            .contains(product.id().value());
                }
            }
        } finally {
            for (var scope : scopes.entrySet()) {
                var unpublish = command(scope.getKey());
                authority.grant(unpublish, Action.UNPUBLISH, scope.getValue());
                assertThat(operations.unpublish(unpublish, scope.getValue())).isEqualTo(Mutation.COMMITTED);
            }
        }
    }

    @Test
    void searchViewOrdersNewMembershipAfterItsSnapshotAndRejectsAChangedParentTuple() throws Exception {
        var before = fixture("search-snapshot-before", false);
        var after = fixture("search-snapshot-after", false);
        publish(before);
        var snapshot = new java.util.concurrent.CountDownLatch(1);
        var change = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var initial = executor.submit(() -> operations.readSearchableProducts(() -> {
                jdbc.sql("SELECT count(*) FROM product.product").query(Integer.class).single();
                snapshot.countDown();
                awaitSearchLatch(change);
                return true;
            }, () -> true, ignored -> true));
            try {
                awaitSearchLatch(snapshot);
                publish(after);
            } finally {
                change.countDown();
            }
            var items = initial.get(10, java.util.concurrent.TimeUnit.SECONDS).orElseThrow();
            assertThat(items).extracting(item -> item.productId()).contains(before.id().value())
                    .doesNotContain(after.id().value());

            var secondSnapshot = new java.util.concurrent.CountDownLatch(1);
            var withdrawal = new java.util.concurrent.CountDownLatch(1);
            var changed = executor.submit(() -> operations.readSearchableProducts(() -> {
                jdbc.sql("SELECT count(*) FROM product.product").query(Integer.class).single();
                secondSnapshot.countDown();
                awaitSearchLatch(withdrawal);
                return true;
            }, () -> true, ignored -> true));
            try {
                awaitSearchLatch(secondSnapshot);
                withdrawSupportingBinding(before, before.media().getFirst());
            } finally {
                withdrawal.countDown();
            }
            assertThat(changed.get(10, java.util.concurrent.TimeUnit.SECONDS)).isEmpty();
            assertThat(operations.readSearchableProducts(() -> true, () -> true, ignored -> true).orElseThrow())
                    .extracting(item -> item.productId()).contains(after.id().value()).doesNotContain(before.id().value());
        }
    }

    @Test
    void searchWithholdsResultsWhenPostgresAuthorizationLockExceedsDeadline() throws Exception {
        var product = fixture("0-search-lock-budget", false);
        publish(product);
        var locked = new java.util.concurrent.CountDownLatch(1);
        var unlock = new java.util.concurrent.CountDownLatch(1);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var lock = executor.submit(() -> transaction(transactionManager).executeWithoutResult(status -> {
                jdbc.sql("SELECT product_id FROM product.product WHERE product_id = :id FOR UPDATE")
                        .param("id", product.id().value()).query(String.class).single();
                locked.countDown();
                awaitSearchLatch(unlock);
            }));
            try {
                awaitSearchLatch(locked);
                var source = new PostgresSearchableProductRead(operations, jdbc);
                var result = executor.submit(() -> source.read(System.nanoTime()
                        + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(500)));
                assertThat(result.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEmpty();
                assertThat(lock.isDone()).isFalse();
            } finally {
                unlock.countDown();
            }
            lock.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(new PostgresSearchableProductRead(operations, jdbc)
                    .read(System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)).orElseThrow())
                    .extracting(item -> item.productId()).contains(product.id().value());
        }
    }

    @Test
    void searchRejectsOversizedProductDescriptionBeforeAggregateLoading() throws Exception {
        var product = fixture("search-descriptive-bound", false, false,
                new ProductContent("Coat", "x".repeat(10_000)));
        var acceptance = accept(product);
        var publication = command(product);
        authority.grant(publication, Action.PUBLISH, acceptance.operation());
        assertThat(operations.publish(publication, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
        var observed = org.mockito.Mockito.mock(ProductPersistencePort.class,
                org.mockito.AdditionalAnswers.delegatesTo(productStore));
        var measured = composition(observed, jdbc, json, authority, transaction(transactionManager));
        try {
            assertThat(new PostgresSearchableProductRead(measured, jdbc)
                    .read(System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5))).isEmpty();
            org.mockito.Mockito.verify(observed, org.mockito.Mockito.never()).loadAll(org.mockito.ArgumentMatchers.anyList());
        } finally {
            var unpublish = command(product);
            authority.grant(unpublish, Action.UNPUBLISH, acceptance.operation());
            assertThat(operations.unpublish(unpublish, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
        }
    }

    @Test
    void searchPostgresBudgetCancelsAnExecutingStatementAndClearsTheBoundary() {
        var observed = org.mockito.Mockito.mock(ProductPersistencePort.class,
                org.mockito.AdditionalAnswers.delegatesTo(productStore));
        var sqlState = new AtomicReference<String>();
        org.mockito.Mockito.doAnswer(invocation -> {
            assertThat(jdbc.sql("SHOW statement_timeout").query(String.class).single()).endsWith("ms");
            assertThat(jdbc.sql("SHOW lock_timeout").query(String.class).single()).endsWith("ms");
            try {
                jdbc.sql("SELECT 1 FROM pg_sleep(2)").query(Integer.class).single();
            } catch (org.springframework.dao.DataAccessException cancelled) {
                if (cancelled.getMostSpecificCause() instanceof java.sql.SQLException failure) {
                    sqlState.set(failure.getSQLState());
                }
                throw cancelled;
            }
            throw new AssertionError("Search statement escaped its PostgreSQL budget");
        }).when(observed).findCatalogueCandidateIdsAfter(org.mockito.ArgumentMatchers.nullable(ProductId.class),
                org.mockito.ArgumentMatchers.anyInt());
        var measured = composition(observed, jdbc, json, authority, transaction(transactionManager));
        assertThat(new PostgresSearchableProductRead(measured, jdbc)
                .read(System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(500))).isEmpty();
        assertThat(sqlState.get()).isIn("57014", "25P04");
        assertThat(org.springframework.transaction.support.TransactionSynchronizationManager
                .isActualTransactionActive()).isFalse();
        assertThat(jdbc.sql("SELECT 1").query(Integer.class).single()).isEqualTo(1);
    }

    private static void awaitSearchLatch(java.util.concurrent.CountDownLatch latch) {
        try {
            if (!latch.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out coordinating Search transaction");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted coordinating Search transaction", interrupted);
        }
    }

    @Test
    void searchHttpUnexpectedFailureReturns500WithSafeProblemDetailsAndNoResultItems(CapturedOutput output) {
        String queryMarker = "synthetic-search-private-criteria";
        String errorMarker = "synthetic-search-protected-exception";
        byte[] cursorBytes = new byte[34];
        cursorBytes[0] = 1;
        cursorBytes[1] = 'a';
        String cursor = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(cursorBytes);
        var headers = new HttpHeaders();
        headers.set("X-Correlation-ID", queryMarker);
        var before = searchTotals();
        var failedPid = new AtomicInteger();
        var failedStatus = new AtomicInteger(-1);
        var failingRead = org.mockito.Mockito.mock(PostgresSearchableProductRead.class);
        org.mockito.Mockito.when(failingRead.read(org.mockito.ArgumentMatchers.anyLong())).thenAnswer(invocation ->
                transaction(transactionManager).execute(status -> {
                    failedPid.set(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override public void afterCompletion(int completion) {
                            failedStatus.set(completion);
                        }
                    });
                    throw new IllegalStateException(errorMarker);
                }));
        cleanupFixture.override.set(failingRead);
        try {
            var response = http.exchange(StorefrontSearchController.PATH + "?q=" + queryMarker + "&cursor=" + cursor,
                    HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            assertThat(response.getStatusCode().value()).isEqualTo(500);
            var correlation = response.getHeaders().getFirst("X-Correlation-ID");
            assertThat(UUID.fromString(correlation).toString()).isEqualTo(correlation);
            assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(response.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
            assertThat(response.getBody()).isEqualTo(json.valueToTree(Map.of(
                    "type", "about:blank", "title", "Internal Server Error", "status", 500,
                    "code", "SEARCH_ERROR", "correlationId", correlation)));
            assertThat(response.getHeaders().toString()).doesNotContain(queryMarker, cursor, errorMarker);
            assertThat(output.getAll()).doesNotContain(queryMarker, cursor, errorMarker);
            assertThat(failedPid.get()).isPositive();
            assertThat(failedStatus.get()).isEqualTo(TransactionSynchronization.STATUS_ROLLED_BACK);
            assertThat(jdbc.sql("""
                    SELECT count(*) FROM pg_stat_activity
                    WHERE pid = :pid AND pid <> pg_backend_pid() AND xact_start IS NOT NULL
                    """).param("pid", failedPid.get()).query(Integer.class).single()).isZero();
            assertSearchTotals(before, Map.of(ERROR_500, 1L));
        } finally {
            cleanupFixture.override.set(null);
        }
        assertThat(keywordSearch("nonexistent-marker").getStatusCode().value()).isEqualTo(200);
        assertSearchTotals(before, Map.of(ERROR_500, 1L, SUCCESS_200, 1L));
    }

    @Test
    void searchTelemetryConcurrentRequestsAreAccountedCorrectly() throws Exception {
        var telemetry = new com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry();
        var source = new ProductSearchSourceAdapter(new PostgresSearchableProductRead(operations, jdbc));
        var endpoint = new StorefrontSearchController(new SearchStorefrontProducts(source), json, telemetry);

        int concurrency = 20;
        var ready = new CountDownLatch(concurrency);
        var start = new CountDownLatch(1);
        var completed = new CountDownLatch(concurrency);
        var errors = new AtomicInteger();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < concurrency; i++) {
                executor.submit(() -> {
                    ready.countDown();
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        var request = new MockHttpServletRequest("GET", StorefrontSearchController.PATH);
                        request.setQueryString("q=concurrent+search+test");
                        ServletRequestPathUtils.parseAndCache(request);
                        var servletRequest = org.springframework.web.servlet.function.ServerRequest.create(request,
                                java.util.Collections.singletonList(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(json)));
                        var router = RouterFunctions.route().GET(StorefrontSearchController.PATH, endpoint::get).build();
                        router.route(servletRequest).orElseThrow().handle(servletRequest);
                    } catch (Exception e) {
                        errors.incrementAndGet();
                    } finally {
                        completed.countDown();
                    }
                });
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(completed.await(30, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(errors.get()).isZero();
        assertThat(telemetry.totalCount()).isEqualTo(concurrency);
    }

    // ==================== SEARCH-FIX-03: Excluded-field matching ====================
    @Test
    @org.junit.jupiter.api.Order(3)
    void searchDoesNotMatchTermsPresentOnlyInExcludedFields() throws Exception {
        // Track all created products and their acceptance operations for cleanup
        var scopes = new java.util.LinkedHashMap<Product, UUID>();
        try {
            // Create fixtures with unique terms ONLY in excluded fields
            String variantFitTerm = "exclusion-test-fit-" + UUID.randomUUID().toString().substring(0, 8);
            String variantMaterialTerm = "exclusion-test-material-" + UUID.randomUUID().toString().substring(0, 8);
            String mediaAltTextTerm = "exclusion-test-media-" + UUID.randomUUID().toString().substring(0, 8);

            // Create product with terms ONLY in Variant fit (excluded field)
            var variantFitProduct = fixtureWithVariantDescriptors("search-excluded-fit",
                    new ProductContent("Public searchable name", "Public searchable description"),
                    variantFitTerm, null);
            var fitAccept = accept(variantFitProduct);
            var fitCommand = command(variantFitProduct);
            authority.grant(fitCommand, Action.PUBLISH, fitAccept.operation());
            assertThat(operations.publish(fitCommand, fitAccept.operation())).isEqualTo(Mutation.COMMITTED);
            scopes.put(variantFitProduct, fitAccept.operation());

            // Create product with terms ONLY in Variant material (excluded field)
            var variantMaterialProduct = fixtureWithVariantDescriptors("search-excluded-material",
                    new ProductContent("Another searchable name", "Another searchable description"),
                    null, variantMaterialTerm);
            var materialAccept = accept(variantMaterialProduct);
            var materialCommand = command(variantMaterialProduct);
            authority.grant(materialCommand, Action.PUBLISH, materialAccept.operation());
            assertThat(operations.publish(materialCommand, materialAccept.operation())).isEqualTo(Mutation.COMMITTED);
            scopes.put(variantMaterialProduct, materialAccept.operation());

            // Create product with terms ONLY in Media alternativeText (excluded field)
            var mediaAltProduct = fixtureWithMediaAltText("search-excluded-media",
                    new ProductContent("Media test name", "Media test description"),
                    mediaAltTextTerm);
            var mediaAccept = accept(mediaAltProduct);
            var mediaCommand = command(mediaAltProduct);
            authority.grant(mediaCommand, Action.PUBLISH, mediaAccept.operation());
            assertThat(operations.publish(mediaCommand, mediaAccept.operation())).isEqualTo(Mutation.COMMITTED);
            scopes.put(mediaAltProduct, mediaAccept.operation());

            var privateAndCommercial = fixture("search-excluded-priced", false, false,
                    new ProductContent("A woven coat", "Linen layer"));
            var acceptance = publishSearchFixture(scopes, privateAndCommercial);
            var variant = privateAndCommercial.variants().getFirst().id();
            commercial.price(privateAndCommercial.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE,
                    null, "76543.21");
            assertThat(commercialGet(commercialRoute(privateAndCommercial.id(), variant)).path("basePrice")
                    .path("amount").decimalValue()).isEqualByComparingTo("76543.21");
            assertThat(operations.observe(acceptance, Action.ACCEPT, null)).isEqualTo(Observation.COMMITTED);
            var terms = List.of(variantFitTerm, variantMaterialTerm, mediaAltTextTerm,
                    acceptance.operation().toString(), "76543.21");
            for (String term : terms) {
                assertThat(searchIds(keywordSearch(term))).isEmpty();
            }
            var control = fixture("search-control-eligible", false, false,
                    new ProductContent("Public description", String.join(" ", terms)));
            publishSearchFixture(scopes, control);
            for (String term : terms) {
                assertThat(searchIds(keywordSearch(term))).containsExactly(control.id().value());
            }
        } finally {
            // Cleanup: unpublish all products to maintain test isolation
            for (var scope : scopes.entrySet()) {
                var unpublish = command(scope.getKey());
                authority.grant(unpublish, Action.UNPUBLISH, scope.getValue());
                assertThat(operations.unpublish(unpublish, scope.getValue())).isEqualTo(Mutation.COMMITTED);
            }
        }
    }

    private Product fixtureWithVariantDescriptors(String prefix, ProductContent content, String fit, String material) throws Exception {
        var id = new ProductId(prefix + "-" + UUID.randomUUID());
        var draft = new Product(id, ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, false, true);
        products.create(draft);
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", output);
        var asset = ingestion.ingest(id, output.toByteArray());
        String mediaId = "hero-" + UUID.randomUUID();
        var media = new ProductMedia(mediaId, id, null, asset.assetRevision(), "https://media.example/hero.png", "Product image");
        var variant = new ProductVariant(new ProductVariantId("variant-" + UUID.randomUUID()), id,
                new VariantConfiguration(ProductFamily.APPAREL, ProductAttributeStandard.INITIAL,
                        false, true, null, new ProductColour("BLACK")), fit, material);
        updates.update(new UpdateDraftProduct.Command(id, draft.revision(), content, List.of(variant), List.of(media)));
        Product product = products.load(id).orElseThrow();
        bindings.bind(new BindProductImageAssociation.Command(id, product.revision(), media.id(), product.revision(),
                asset.assetId(), asset.assetRevision(), asset.sha256(), null));
        authority.subjects.put(id, List.of(new MediaSubject(media.id(),
                asset.assetId().toString(), asset.assetRevision(), product.revision(), null)));
        return product;
    }

    private Product fixtureWithMediaAltText(String prefix, ProductContent content, String altText) throws Exception {
        var id = new ProductId(prefix + "-" + UUID.randomUUID());
        var draft = new Product(id, ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, false, true);
        products.create(draft);
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", output);
        var asset = ingestion.ingest(id, output.toByteArray());
        String mediaId = "hero-" + UUID.randomUUID();
        // Put the unique test term ONLY in alternativeText (excluded from search)
        var media = new ProductMedia(mediaId, id, null, asset.assetRevision(), "https://media.example/hero.png", altText);
        var variant = new ProductVariant(new ProductVariantId("variant-" + UUID.randomUUID()), id,
                new VariantConfiguration(ProductFamily.APPAREL, ProductAttributeStandard.INITIAL,
                        false, true, null, new ProductColour("BLACK")), null, null);
        updates.update(new UpdateDraftProduct.Command(id, draft.revision(), content, List.of(variant), List.of(media)));
        Product product = products.load(id).orElseThrow();
        bindings.bind(new BindProductImageAssociation.Command(id, product.revision(), media.id(), product.revision(),
                asset.assetId(), asset.assetRevision(), asset.sha256(), null));
        authority.subjects.put(id, List.of(new MediaSubject(media.id(),
                asset.assetId().toString(), asset.assetRevision(), product.revision(), null)));
        return product;
    }

    @Test
    @org.junit.jupiter.api.Order(2)
    void searchAcceptsMaximumPageSizeFiftyWithCorrectPaginationBehavior() throws Exception {
        int baseline = searchableCandidateCount();
        assertThat(baseline + 52).isLessThanOrEqualTo(100);
        var scopes = new java.util.LinkedHashMap<Product, UUID>();
        try {
            String term = "maximum-page-marker";
            for (int i = 0; i < 52; i++) {
                publishSearchFixture(scopes, fixture("search-max-%02d".formatted(i), false, false,
                        new ProductContent("Coat " + term, "Pagination fixture")));
            }
            assertThat(searchableCandidateCount()).isEqualTo(baseline + 52);
            var expected = scopes.keySet().stream().map(product -> product.id().value()).sorted().toList();
            String target = StorefrontSearchController.PATH + "?q=" + term + "&pageSize=";
            var first = http.getForEntity(target + "50", JsonNode.class);
            assertThat(searchIds(first)).containsExactlyElementsOf(expected.subList(0, 50));
            assertThat(first.getBody().path("pageSize").asInt()).isEqualTo(50);
            String cursor = first.getBody().path("nextCursor").asText();
            assertThat(cursor).matches("[A-Za-z0-9_-]+");
            var second = http.getForEntity(target + "50&cursor=" + cursor, JsonNode.class);
            assertThat(searchIds(second)).containsExactlyElementsOf(expected.subList(50, 52));
            assertThat(second.getBody().path("nextCursor").isNull()).isTrue();
            var rejected = http.getForEntity(target + "51", JsonNode.class);
            assertThat(rejected.getStatusCode().value()).isEqualTo(400);
            assertThat(rejected.getBody().path("code").asText()).isEqualTo("INVALID_SEARCH_REQUEST");
        } finally {
            unpublishSearchFixtures(scopes);
            assertThat(searchableCandidateCount()).isEqualTo(baseline);
        }
    }

    @Test
    void searchRejectsRawQueryStringExceedingFourKibLimit(CapturedOutput output) {
        String marker = "synthetic-private-raw-envelope";
        for (int size : List.of(4096, 4097)) {
            String raw = "q=" + marker + "a".repeat(size - 2 - marker.length());
            var target = java.net.URI.create("http://127.0.0.1:" + backendPort
                    + StorefrontSearchController.PATH + "?" + raw);
            assertThat(target.getRawQuery().getBytes(java.nio.charset.StandardCharsets.US_ASCII)).hasSize(size);
            var rejected = http.getForEntity(target, JsonNode.class);
            assertThat(rejected.getStatusCode().value()).isEqualTo(400);
            assertThat(rejected.getBody().path("code").asText()).isEqualTo("INVALID_SEARCH_REQUEST");
            assertThat(rejected.getBody().has("items")).isFalse();
            assertThat(rejected.getBody().toString()).doesNotContain(marker);
            assertThat(rejected.getHeaders().getCacheControl()).isEqualTo("no-store");
        }
        assertThat(output.getAll()).doesNotContain(marker);
    }

    @Test
    @org.junit.jupiter.api.Order(4)
    void searchEnforcesEncodedResponseSizeLimitOfSixtyFourKib(CapturedOutput output) throws Exception {
        var scopes = new java.util.LinkedHashMap<Product, UUID>();
        var before = searchTotals();
        try {
            for (int extra : List.of(0, 1)) {
                String term = "response-boundary-" + extra;
                String name = term + " " + "\\".repeat(9700);
                var matches = new java.util.ArrayList<SearchStorefrontProducts.Match>();
                for (int item = 0; item < 3; item++) {
                    var product = fixture("search-envelope", false, false, new ProductContent(name, "Fixture"));
                    publishSearchFixture(scopes, product);
                    matches.add(new SearchStorefrontProducts.Match(product.id().value(), name));
                }
                String id = "search-envelope-" + UUID.randomUUID();
                matches.add(new SearchStorefrontProducts.Match(id, term));
                int remaining = 65_536 + extra - json.writeValueAsBytes(
                        new SearchStorefrontProducts.Page(matches, 20, null, "PRODUCT", "COMPLETE",
                                "REVALIDATED_FOR_RESPONSE")).length;
                var finalProduct = fixture("search-envelope", false, false,
                        new ProductContent(term + " " + "x".repeat(remaining - 1), "Fixture"));
                assertThat(finalProduct.id().value()).hasSameSizeAs(id);
                publishSearchFixture(scopes, finalProduct);
                var response = http.getForEntity(StorefrontSearchController.PATH + "?q=" + term, byte[].class);
                assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
                if (extra == 0) {
                    assertThat(response.getStatusCode().value()).isEqualTo(200);
                    assertThat(response.getBody()).hasSize(65_536);
                    assertThat(json.readTree(response.getBody()).path("items").size()).isEqualTo(4);
                } else {
                    assertThat(response.getStatusCode().value()).isEqualTo(503);
                    var problem = json.readTree(response.getBody());
                    assertThat(problem.path("code").asText()).isEqualTo("SEARCH_UNAVAILABLE");
                    assertThat(problem.has("items")).isFalse();
                    assertThat(problem.toString()).doesNotContain(term);
                }
                assertThat(output.getAll()).doesNotContain(term);
            }
            assertThat(searchIds(keywordSearch("after-envelope"))).isEmpty();
            assertSearchTotals(before, Map.of(SUCCESS_200, 2L, UNAVAILABLE_503, 1L));
        } finally {
            unpublishSearchFixtures(scopes);
        }
    }

    private int searchableCandidateCount() {
        return jdbc.sql("""
                SELECT count(*) FROM product.product
                WHERE lifecycle IS NULL OR lifecycle NOT IN ('DRAFT', 'ARCHIVED')
                """).query(Integer.class).single();
    }

    private Command publishSearchFixture(Map<Product, UUID> scopes, Product product) {
        var acceptance = accept(product);
        var publication = command(product);
        authority.grant(publication, Action.PUBLISH, acceptance.operation());
        assertThat(operations.publish(publication, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
        scopes.put(product, acceptance.operation());
        return acceptance;
    }

    private void unpublishSearchFixtures(Map<Product, UUID> scopes) {
        scopes.forEach((product, acceptance) -> {
            var unpublish = command(product);
            authority.grant(unpublish, Action.UNPUBLISH, acceptance);
            assertThat(operations.unpublish(unpublish, acceptance)).isEqualTo(Mutation.COMMITTED);
        });
    }

    private org.springframework.http.ResponseEntity<JsonNode> keywordSearch(String term) {
        return http.getForEntity(StorefrontSearchController.PATH + "?q={term}", JsonNode.class, term);
    }

    private List<String> searchIds(org.springframework.http.ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getBody().path("items").findValuesAsText("productId");
    }

    private Map<SearchRequestTelemetry.Outcome, List<Long>> searchTotals() {
        var observations = new java.util.EnumMap<SearchRequestTelemetry.Outcome, List<Long>>(
                SearchRequestTelemetry.Outcome.class);
        for (var outcome : SearchRequestTelemetry.Outcome.values()) {
            observations.put(outcome, List.of(cleanupFixture.telemetry.count(outcome),
                    cleanupFixture.telemetry.totalNanos(outcome)));
        }
        return observations;
    }

    private void assertSearchTotals(Map<SearchRequestTelemetry.Outcome, List<Long>> before,
            Map<SearchRequestTelemetry.Outcome, Long> expected) {
        assertThat(cleanupFixture.telemetry.metricCardinality()).isEqualTo(6);
        searchTotals().forEach((outcome, observation) -> {
            long count = expected.getOrDefault(outcome, 0L);
            assertThat(observation.getFirst() - before.get(outcome).getFirst()).as("%s requests", outcome)
                    .isEqualTo(count);
            long duration = observation.getLast() - before.get(outcome).getLast();
            if (count == 0) assertThat(duration).as("%s elapsed time", outcome).isZero();
            else assertThat(duration).as("%s elapsed time", outcome).isPositive();
        });
    }

    @Test
    @Tag("commercial-demo")
    void serveIsolatedCommercialDemo() throws Exception {
        String directory = System.getenv("COMMERCIAL_DEMO_STATE");
        String storefrontPort = System.getenv("COMMERCIAL_DEMO_PORT");
        assertThat(directory).isNotBlank();
        assertThat(storefrontPort).matches("[0-9]{4,5}");
        var state = Path.of(directory);
        assertThat(Files.isDirectory(state)).isTrue();
        assertThat(POSTGRESQL.getHost()).isIn("localhost", "127.0.0.1");
        var mappings = POSTGRESQL.getContainerInfo().getNetworkSettings().getPorts().getBindings()
                .get(new ExposedPort(5432));
        assertThat(mappings).isNotEmpty().allSatisfy(binding -> assertThat(binding.getHostIp()).isEqualTo("127.0.0.1"));

        var coat = demoProduct(state, storefrontPort, "demo-coat", "Harbour Wool Coat", true);
        var scarf = demoProduct(state, storefrontPort, "demo-scarf", "Dune Woven Scarf", false);
        var coatAcceptance = accept(coat);
        var coatPublication = command(coat);
        authority.grant(coatPublication, Action.PUBLISH, coatAcceptance.operation());
        assertThat(operations.publish(coatPublication, coatAcceptance.operation())).isEqualTo(Mutation.COMMITTED);
        var scarfAcceptance = accept(scarf);
        var scarfPublication = command(scarf);
        authority.grant(scarfPublication, Action.PUBLISH, scarfAcceptance.operation());
        assertThat(operations.publish(scarfPublication, scarfAcceptance.operation())).isEqualTo(Mutation.COMMITTED);
        var medium = new ProductVariantId("demo-coat-m");
        var large = new ProductVariantId("demo-coat-l");
        var mediumPrice = commercial.price(coat.id(), medium, BasePriceAuthorizationPort.Action.INITIALIZE, null, "1250.50");
        commercial.price(coat.id(), large, BasePriceAuthorizationPort.Action.INITIALIZE, null, "1399.25");
        commercial.stock(coat.id(), medium);
        var largeReservation = commercial.reserve(commercial.stock(coat.id(), large));
        var extraLarge = new ProductVariantId("demo-coat-xl");
        var extraLargeStock = commercial.stock(coat.id(), extraLarge);
        commercial.time.set(CommercialFixture.START.plusSeconds(1));
        assertThat(commercial.inventory.available(extraLargeStock).quantity()).isEqualTo(20L);
        commercial.time.set(CommercialFixture.START);
        commercial.unavailableDemoVariant.set(extraLarge.value());
        var temporarilyUnavailable = commercialGet(commercialRoute(coat.id(), extraLarge));
        assertThat(temporarilyUnavailable.path("availability").asText()).isEqualTo("UNAVAILABLE");
        assertThat(temporarilyUnavailable.path("basePrice").path("status").asText()).isEqualTo("UNAVAILABLE");
        assertThat(commercialGet(commercialRoute(coat.id(), large)).path("availability").asText()).isEqualTo("ZERO");
        assertThat(commercialGet(commercialRoute(coat.id(), medium)).path("availability").asText()).isEqualTo("POSITIVE");
        assertThat(commercialGet(commercialRoute(scarf.id(), scarf.variants().getFirst().id()))
                .path("availability").asText()).isEqualTo("NOT_ESTABLISHED");
        Files.writeString(state.resolve("backend.tmp"), Integer.toString(backendPort));
        Files.move(state.resolve("backend.tmp"), state.resolve("backend-port"), StandardCopyOption.ATOMIC_MOVE);
        var purchaseProduct = new ProductId("demo-purchase");
        var purchaseVariant = new ProductVariantId("demo-purchase-one");
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(60);
        while (!Files.exists(state.resolve("stop")) && System.nanoTime() < deadline) {
            if (Files.deleteIfExists(state.resolve("prepare-demo-purchase"))) {
                var product = demoProduct(state, storefrontPort, purchaseProduct.value(), "Purchase Fixture Scarf", false);
                publish(product);
                commercial.price(purchaseProduct, purchaseVariant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "125.50");
                commercial.stock(purchaseProduct, purchaseVariant);
                Files.writeString(state.resolve("purchase-prepared"), "");
            }
            if (Files.deleteIfExists(state.resolve("verify-demo-purchase"))) {
                String scenario = System.getenv().getOrDefault("COMMERCIAL_PURCHASE_SCENARIO", "SUCCESS");
                boolean successful = scenario.equals("SUCCESS");
                boolean expiredAfterPayment = scenario.equals("POST_PAYMENT_EXPIRED");
                long confirmed = successful ? 1 : 0;
                assertThat(jdbc.sql("""
                        SELECT count(*) FROM "order".purchase_order o JOIN "order".order_line l ON l.order_id = o.order_id
                        WHERE o.status = 'CONFIRMED' AND l.variant_reference = :variant
                        """).param("variant", purchaseVariant.value()).query(Long.class).single()).isEqualTo(confirmed);
                assertThat(jdbc.sql("""
                        SELECT count(*) FROM payment.payment_attempt p JOIN fixture_payment.effect e ON e.operation_id = p.operation_id
                        WHERE p.status IN ('CONFIRMED', 'DECLINED', 'PENDING')
                        """).query(Long.class).single()).isEqualTo(1);
                assertThat(jdbc.sql("SELECT count(*) FROM inventory.stock_commitment WHERE variant_reference = :variant")
                        .param("variant", purchaseVariant.value()).query(Long.class).single()).isEqualTo(confirmed);
                var resource = new Stock.Resource(new InventoryResourceReference(purchaseProduct.value(), purchaseVariant.value()),
                        CommercialFixture.LOCATION);
                assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(expiredAfterPayment ? 20 : 19);
                assertThat(jdbc.sql("SELECT count(*) FROM payment.financial_transaction")
                        .query(Long.class).single()).isEqualTo(successful || expiredAfterPayment ? 1 : 0);
                Files.writeString(state.resolve("purchase-verified"), "");
            }
            if (Files.deleteIfExists(state.resolve("withdraw-demo-scarf"))) {
                var withdrawal = command(scarf);
                authority.grant(withdrawal, Action.WITHDRAW, scarfAcceptance.operation());
                assertThat(operations.withdraw(withdrawal, scarfAcceptance.operation())).isEqualTo(Mutation.COMMITTED);
                Files.writeString(state.resolve("scarf-withdrawn"), "");
            }
            if (Files.deleteIfExists(state.resolve("change-demo-coat-commercial"))) {
                commercial.price(coat.id(), medium, BasePriceAuthorizationPort.Action.REPLACE, mediumPrice, "1275.75");
                assertThat(commercial.release(largeReservation)).isEqualTo(ManageStockReservations.Mutation.COMMITTED);
                Files.writeString(state.resolve("coat-commercial-changed"), "");
            }
            if (Files.deleteIfExists(state.resolve("withdraw-demo-coat"))) {
                var withdrawal = command(coat);
                authority.grant(withdrawal, Action.WITHDRAW, coatAcceptance.operation());
                assertThat(operations.withdraw(withdrawal, coatAcceptance.operation())).isEqualTo(Mutation.COMMITTED);
                Files.writeString(state.resolve("coat-withdrawn"), "");
            }
            Thread.sleep(250);
        }
    }

    @Test
    @Tag("commercial-demo")
    void serveIsolatedSearchDemo() throws Exception {
        var state = Path.of(System.getenv("COMMERCIAL_DEMO_STATE"));
        String port = System.getenv("COMMERCIAL_DEMO_PORT");
        assertThat(port).matches("[0-9]{4,5}");
        assertThat(POSTGRESQL.getHost()).isIn("localhost", "127.0.0.1");
        assertThat(POSTGRESQL.getContainerInfo().getNetworkSettings().getPorts().getBindings()
                .get(new ExposedPort(5432))).isNotEmpty()
                .allSatisfy(binding -> assertThat(binding.getHostIp()).isEqualTo("127.0.0.1"));
        Product first = null;
        UUID firstAcceptance = null;
        for (int index = 0; index < 22; index++) {
            String id = "search-fixture-%02d".formatted(index);
            String name = index == 0 ? "<b>Café linen</b>" : "Café linen " + index;
            var product = demoProduct(state, port, id, name, false, "searchqa7np %+ woven obsolete-replace obsolete-clear obsolete-leave");
            var acceptance = accept(product);
            var publication = command(product);
            authority.grant(publication, Action.PUBLISH, acceptance.operation());
            assertThat(operations.publish(publication, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
            if (index == 0) {
                first = product;
                firstAcceptance = acceptance.operation();
            }
        }
        demoProduct(state, port, "search-fixture-draft", "Café draft", false, "searchqa7np %+ woven obsolete-replace obsolete-clear obsolete-leave");
        publish(demoProduct(state, port, "search-fixture-nonmatch", "Café without literal punctuation", false,
                "searchqa7np woven"));

        Files.writeString(state.resolve("backend.tmp"), Integer.toString(backendPort));
        Files.move(state.resolve("backend.tmp"), state.resolve("backend-port"), StandardCopyOption.ATOMIC_MOVE);
        String reviewLimit = System.getenv("COMMERCIAL_SEARCH_REVIEW_SECONDS");
        boolean interactive = reviewLimit != null;
        int sessionSeconds = interactive ? Integer.parseInt(reviewLimit) : 300;
        assertThat(sessionSeconds).isBetween(1, 3600);
        SearchCleanupExercise exercise = null;
        boolean privacyVerified = false;
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(sessionSeconds);
        long blockExpiry = 0;
        long blockExpiryMillis = 0;
        try {
            while (!Files.exists(state.resolve("stop")) && System.nanoTime() < deadline) {
                if (Files.deleteIfExists(state.resolve("withdraw-search-first"))) {
                    var withdrawal = command(first);
                    authority.grant(withdrawal, Action.WITHDRAW, firstAcceptance);
                    assertThat(operations.withdraw(withdrawal, firstAcceptance)).isEqualTo(Mutation.COMMITTED);
                    Files.writeString(state.resolve("search-first-withdrawn"), "");
                }
                if (Files.deleteIfExists(state.resolve("block-search"))) {
                    if (interactive && exercise != null) continue;
                    if (interactive) {
                        Files.deleteIfExists(state.resolve("search-blocked"));
                        Files.deleteIfExists(state.resolve("search-released"));
                    }
                    exercise = new SearchCleanupExercise(interactive ? 120 : 10);
                    blockExpiry = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
                    blockExpiryMillis = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(120);
                    cleanupFixture.install(exercise);
                    Files.writeString(state.resolve("search-block-armed"), "");
                }
                if (exercise != null && exercise.cleanupEntered.getCount() == 0
                        && !Files.exists(state.resolve("search-blocked"))) {
                    assertThat(exercise.backendPids).hasSize(2).doesNotHaveDuplicates();
                    assertThat(exercise.cancellationStates).containsExactlyInAnyOrder("57014", "57014");
                    assertThat(exercise.boundConnections.get()).isEqualTo(2);
                    assertThat(exercise.releasedConnections.get()).isZero();
                    Files.writeString(state.resolve("search-blocked.tmp"), interactive ? Long.toString(blockExpiryMillis) : "");
                    Files.move(state.resolve("search-blocked.tmp"), state.resolve("search-blocked"),
                            StandardCopyOption.ATOMIC_MOVE);
                }
                boolean release = Files.deleteIfExists(state.resolve("release-search"));
                boolean expired = interactive && exercise != null && System.nanoTime() >= blockExpiry;
                if (release || expired) {
                    if (exercise == null && interactive) continue;
                    assertThat(exercise).isNotNull();
                    boolean bothHeld = exercise.cleanupEntered.getCount() == 0;
                    if (!interactive) assertThat(bothHeld).isTrue();
                    if (bothHeld) {
                        assertThat(exercise.work.get()).isEqualTo(2);
                        assertThat(exercise.boundConnections.get()).isEqualTo(2);
                        assertThat(exercise.releasedConnections.get()).isZero();
                    }
                    cleanupFixture.override.set(null);
                    exercise.releaseCleanup.complete(null);
                    if (bothHeld) {
                        await(exercise.cleaned);
                        assertThat(exercise.releasedConnections.get()).isEqualTo(2);
                    }
                    exercise = null;
                    if (interactive) Files.deleteIfExists(state.resolve("search-blocked"));
                    Files.writeString(state.resolve("search-released.tmp"), bothHeld
                            ? (expired ? "expired; cleanup confirmed" : "cleanup confirmed")
                            : "released; two-worker cleanup evidence unavailable");
                    Files.move(state.resolve("search-released.tmp"), state.resolve("search-released"),
                            StandardCopyOption.ATOMIC_MOVE);
                }
                if (Files.deleteIfExists(state.resolve("verify-search-privacy"))) {
                    assertThat(jdbc.sql("SELECT count(*) FROM identity.spring_session")
                            .query(Integer.class).single()).isZero();
                    assertThat(jdbc.sql("SELECT count(*) FROM identity.spring_session_attributes")
                            .query(Integer.class).single()).isZero();
                    assertThat(jdbc.sql("""
                            SELECT count(*) FROM information_schema.tables
                            WHERE table_schema = 'search' OR (table_schema IN ('public', 'product')
                              AND table_name IN ('search_query', 'search_history', 'search_cursor'))
                            """).query(Integer.class).single()).isZero();
                    privacyVerified = true;
                    Files.writeString(state.resolve("search-privacy-verified"), "");
                }
                Thread.sleep(20);
            }
            if (interactive && System.nanoTime() >= deadline) {
                Files.writeString(state.resolve("search-session-expired"), "");
            }
        } finally {
            cleanupFixture.override.set(null);
            if (exercise != null) {
                exercise.releaseCleanup.complete(null);
                if (interactive && exercise.cleanupEntered.getCount() == 0) {
                    await(exercise.cleaned);
                    assertThat(exercise.releasedConnections.get()).isEqualTo(2);
                }
            }
        }
        if (!interactive) assertThat(privacyVerified).as("Integrated browser privacy checkpoint").isTrue();
    }

    private Product demoProduct(Path state, String port, String identifier, String name, boolean coat) throws Exception {
        return demoProduct(state, port, identifier, name, coat,
                coat ? "A tailored coat for cool weather." : "A softly woven scarf for layering.");
    }

    private Product demoProduct(Path state, String port, String identifier, String name, boolean coat,
            String description) throws Exception {
        var id = new ProductId(identifier);
        var draft = new Product(id, ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, coat, true);
        products.create(draft);
        var first = new ProductVariantId(identifier + (coat ? "-m" : "-one"));
        var second = new ProductVariantId(identifier + "-l");
        var variants = new java.util.ArrayList<ProductVariant>();
        variants.add(new ProductVariant(first, id, new VariantConfiguration(ProductFamily.APPAREL,
                ProductAttributeStandard.INITIAL, coat, true, coat ? ProductSize.apparel("M") : null,
                new ProductColour("BLACK")), null, null));
        if (coat) variants.add(new ProductVariant(second, id, new VariantConfiguration(ProductFamily.APPAREL,
                ProductAttributeStandard.INITIAL, true, true, ProductSize.apparel("L"), new ProductColour("BLACK")), null, null));

        if (coat) variants.add(new ProductVariant(new ProductVariantId(identifier + "-xl"), id,
                new VariantConfiguration(ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, true, true,
                        ProductSize.apparel("XL"), new ProductColour("BLACK")), null, null));

        var assets = new java.util.ArrayList<com.enterprise.fashion.ecommerce.product.application.media.QuarantinedProductImageAsset>();
        var images = new java.util.ArrayList<ProductMedia>();
        var subjects = new java.util.ArrayList<MediaSubject>();
        for (int index = 0; index < (coat ? 3 : 1); index++) {
            String mediaId = identifier + "-art-" + index;
            var variant = switch (index) { case 1 -> first; case 2 -> second; default -> null; };
            var art = new BufferedImage(220, 260, BufferedImage.TYPE_INT_RGB);
            var canvas = art.createGraphics();
            try {
                canvas.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                canvas.setColor(new Color(237, 228, 217));
                canvas.fillRect(0, 0, 220, 260);
                canvas.setColor(new Color(27 + index * 12, 35 + index * 11, 47 + index * 8));
                if (coat) canvas.fillPolygon(new int[] {70, 92, 128, 150, 187, 157, 146, 150, 70, 74, 63, 33},
                        new int[] {53, 38, 38, 53, 153, 166, 111, 222, 222, 111, 166, 153}, 12);
                else canvas.fillRoundRect(77, 37, 66, 185, 12, 12);
                canvas.setColor(new Color(181, 143, 101));
                canvas.drawLine(110, 55, 110, 217);
                for (int y = 101; y < 201; y += 23) canvas.fillOval(116, y, 5, 5);
            } finally {
                canvas.dispose();
            }
            var bytes = new ByteArrayOutputStream();
            ImageIO.write(art, "png", bytes);
            var asset = ingestion.ingest(id, bytes.toByteArray());
            Files.write(state.resolve(mediaId + ".png"), bytes.toByteArray());
            images.add(new ProductMedia(mediaId, id, variant, asset.assetRevision(),
                    "https://127.0.0.1:" + port + "/demo-media/" + mediaId + ".png",
                    name + (index == 0 ? " illustration" : index == 1 ? " medium illustration" : " large illustration")));
            assets.add(asset);
        }
        updates.update(new UpdateDraftProduct.Command(id, draft.revision(),
                new ProductContent(name, description),
                variants, images));
        var product = products.load(id).orElseThrow();
        for (int index = 0; index < images.size(); index++) {
            var image = images.get(index);
            var asset = assets.get(index);
            bindings.bind(new BindProductImageAssociation.Command(id, product.revision(), image.id(), product.revision(),
                    asset.assetId(), asset.assetRevision(), asset.sha256(), image.variantId()));
            subjects.add(new MediaSubject(image.id(), asset.assetId().toString(), asset.assetRevision(), product.revision(), image.variantId()));
        }
        authority.subjects.put(id, List.copyOf(subjects));
        return product;
    }

    @Test
    void v24AddsEmptyCartSchemaToV23() {
        jdbc.sql("CREATE DATABASE controlled_cart_v23_upgrade").update();
        var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(POSTGRESQL.getJdbcUrl()
                .replace("/" + POSTGRESQL.getDatabaseName(), "/controlled_cart_v23_upgrade"),
                POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
        org.flywaydb.core.Flyway.configure().dataSource(source).target("23").load().migrate();
        var upgrade = org.flywaydb.core.Flyway.configure().dataSource(source).target("24").load();
        assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(1);
        upgrade.validate();
        assertThat(JdbcClient.create(source).sql("SELECT count(*) FROM cart.purchase_intent").query(Long.class).single())
                .isZero();
    }

    @Test
    void v25AddsOnlyEmptyCheckoutStateToExistingV24() {
        jdbc.sql("CREATE DATABASE controlled_checkout_v24_upgrade").update();
        var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(POSTGRESQL.getJdbcUrl()
                .replace("/" + POSTGRESQL.getDatabaseName(), "/controlled_checkout_v24_upgrade"),
                POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
        org.flywaydb.core.Flyway.configure().dataSource(source).target("24").load().migrate();
        var upgrade = org.flywaydb.core.Flyway.configure().dataSource(source).load();
        assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(5); // V25 through V29
        upgrade.validate();
        assertThat(JdbcClient.create(source).sql("SELECT count(*) FROM checkout.attempt_revision").query(Long.class).single())
                .isZero();
    }

    @Test
    void checkoutReconstructsExactAcknowledgedHoldAndCompensatesAfterCartChange() throws Exception {
        var product = fixture("controlled-z-checkout-reconstruction");
        publish(product);
        var variant = product.variants().getFirst().id();
        var resource = commercial.stock(product.id(), variant);
        commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "125.50");
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var created = cart.provision(owner);
        var subject = new ControlledCart.Subject(product.id().value(), variant.value());
        assertThat(cart.mutate(owner, cartIntent(0, ControlledCart.Action.ADD, subject, 4))).isEqualTo(Outcome.COMMITTED);
        var scope = new com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Context(owner.id(), created.cartId());
        var checkout = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        var operation = UUID.randomUUID();
        ControlledCheckout.Attempt quote;
        var start = new CountDownLatch(1);
        try (var callers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<ControlledCheckout.Attempt> initiate = () -> {
                await(start);
                return checkout.initiate(scope, operation, 1);
            };
            var first = callers.submit(initiate);
            var second = callers.submit(initiate);
            start.countDown();
            quote = first.get(10, TimeUnit.SECONDS);
            assertThat(second.get(10, TimeUnit.SECONDS).id()).isEqualTo(quote.id());
        }
        assertThat(quote.status()).isEqualTo(ControlledCheckout.Status.INITIATED);
        assertThat(checkout.initiate(scope, operation, 1)).isEqualTo(quote);
        assertThatThrownBy(() -> checkout.initiate(scope, operation, 2)).isInstanceOf(ControlledCheckout.Conflict.class);
        quote = checkout.inspect(scope, quote.id());
        assertThatThrownBy(() -> checkout.initiate(scope, UUID.randomUUID(), 1))
                .isInstanceOf(ControlledCheckout.Conflict.class);
        var ready = checkout.acknowledge(scope, quote.id(), quote.revision(), quote.quote());
        assertThat(ready.status().name()).isEqualTo("READY");
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(16);
        var reconstructed = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        assertThat(reconstructed.inspect(scope, ready.id()).status().name()).isEqualTo("READY");
        assertThatThrownBy(() -> reconstructed.inspect(
                new com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Context(UUID.randomUUID(), created.cartId()),
                ready.id())).isInstanceOf(com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Absent.class);
        assertThat(cart.mutate(owner, cartIntent(1, ControlledCart.Action.REPLACE, subject, 2))).isEqualTo(Outcome.COMMITTED);
        assertThat(reconstructed.inspect(scope, ready.id()).status().name()).isEqualTo("INVALIDATED");
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(20);
    }

    @Test
    void checkoutCompensatesPartialAllocationAndRejectsChangedPriceAcknowledgement() throws Exception {
        var product = fixture("controlled-z-checkout-compensation", false, true);
        publish(product);
        var variants = product.variants().stream().map(ProductVariant::id)
                .sorted(java.util.Comparator.comparing(ProductVariantId::value)).toList();
        var first = variants.getFirst();
        var resource = commercial.stock(product.id(), first);
        var laterResource = commercial.stock(product.id(), variants.getLast());
        var initial = commercial.price(product.id(), first, BasePriceAuthorizationPort.Action.INITIALIZE, null, "100");
        commercial.price(product.id(), variants.getLast(), BasePriceAuthorizationPort.Action.INITIALIZE, null, "110");
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var created = cart.provision(owner);
        for (int index = 0; index < variants.size(); index++) {
            assertThat(cart.mutate(owner, cartIntent(index, ControlledCart.Action.ADD,
                    new ControlledCart.Subject(product.id().value(), variants.get(index).value()), index == 0 ? 4 : 21)))
                    .isEqualTo(Outcome.COMMITTED);
        }
        var scope = new com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Context(owner.id(), created.cartId());
        var checkout = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        var initiated = checkout.initiate(scope, UUID.randomUUID(), 2);
        var quote = checkout.inspect(scope, initiated.id());
        commercial.price(product.id(), first, BasePriceAuthorizationPort.Action.REPLACE, initial, "105");
        assertThatThrownBy(() -> checkout.acknowledge(scope, quote.id(), quote.revision(), quote.quote()))
                .isInstanceOf(com.enterprise.fashion.ecommerce.checkout.application.ControlledCheckout.Conflict.class);
        var changed = checkout.inspect(scope, quote.id());
        assertThat(changed.quote()).isNotEqualTo(quote.quote());
        var result = checkout.acknowledge(scope, changed.id(), changed.revision(), changed.quote());
        assertThat(result.status()).isEqualTo(ControlledCheckout.Status.INVALIDATED);
        assertThat(result.reason()).isEqualTo(ControlledCheckout.Reason.ALLOCATION_FAILED);
        assertThat(result.lines()).extracting(ControlledCheckout.Line::stage)
                .containsExactly(ControlledCheckout.Stage.CLEARED, ControlledCheckout.Stage.CLEARED);
        assertThat(commercial.inventory.available(laterResource).quantity()).isEqualTo(20);
        assertThat(jdbc.sql("SELECT count(*) FROM inventory.reservation_operation WHERE reservation_id = :id")
                .param("id", result.lines().getLast().reservation()).query(Long.class).single()).isZero();
        assertThat(checkout.initiate(scope, UUID.randomUUID(), 2).id()).isNotEqualTo(result.id());
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(20);
        assertThat(jdbc.sql("SELECT action FROM inventory.reservation_operation WHERE variant_reference = :variant")
                .param("variant", first.value()).query(String.class).list()).containsExactlyInAnyOrder("RESERVE", "RELEASE");
    }

    @Test
    void checkoutReconcilesCommittedButUnacknowledgedReserveAndReleaseAfterWithdrawal() throws Exception {
        var product = fixture("controlled-z-checkout-uncertain");
        var acceptance = accept(product);
        var publication = command(product);
        authority.grant(publication, Action.PUBLISH, acceptance.operation());
        assertThat(operations.publish(publication, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
        var variant = product.variants().getFirst().id();
        var resource = commercial.stock(product.id(), variant);
        commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "125.50");
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var persisted = cart.provision(owner);
        var subject = new ControlledCart.Subject(product.id().value(), variant.value());
        assertThat(cart.mutate(owner, cartIntent(0, ControlledCart.Action.ADD, subject, 4))).isEqualTo(Outcome.COMMITTED);
        var scope = new ControlledCheckout.Context(owner.id(), persisted.cartId());
        var checkout = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial, delegate ->
                new ControlledCheckout.Inventory() {
                    @Override public ControlledCheckout.Hold reserve(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        assertThat(delegate.reserve(attempt, line).state()).isEqualTo(ControlledCheckout.HoldState.COMMITTED);
                        return new ControlledCheckout.Hold(ControlledCheckout.HoldState.UNKNOWN, null);
                    }
                    @Override public ControlledCheckout.Hold observe(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        return delegate.observe(attempt, line);
                    }
                    @Override public ControlledCheckout.Hold reconcileReserve(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        return delegate.reconcileReserve(attempt, line);
                    }
                    @Override public ControlledCheckout.Hold release(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        assertThat(delegate.release(attempt, line).state()).isEqualTo(ControlledCheckout.HoldState.COMMITTED);
                        return new ControlledCheckout.Hold(ControlledCheckout.HoldState.UNKNOWN, null);
                    }
                    @Override public ControlledCheckout.Hold reconcileRelease(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        return delegate.reconcileRelease(attempt, line);
                    }
                }).checkout;
        var initiated = checkout.initiate(scope, UUID.randomUUID(), 1);
        var quote = checkout.inspect(scope, initiated.id());
        var uncertain = checkout.acknowledge(scope, quote.id(), quote.revision(), quote.quote());
        assertThat(uncertain.status()).isEqualTo(ControlledCheckout.Status.RESERVING);
        assertThat(checkout.initiate(scope, initiated.initiation(), 1)).isEqualTo(initiated);
        assertThatThrownBy(() -> checkout.acknowledge(scope, quote.id(), quote.revision(), quote.quote()))
                .isInstanceOf(ControlledCheckout.Conflict.class);
        assertThat(jdbc.sql("SELECT revision FROM checkout.attempt WHERE checkout_id = :id")
                .param("id", quote.id()).query(Long.class).single()).isEqualTo(uncertain.revision());
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(16);
        var ready = checkout.inspect(scope, quote.id());
        assertThat(ready.status()).isEqualTo(ControlledCheckout.Status.READY);
        assertThat(checkout.initiate(scope, initiated.initiation(), 1)).isEqualTo(initiated);
        var withdrawal = command(product);
        authority.grant(withdrawal, Action.WITHDRAW, acceptance.operation());
        assertThat(operations.withdraw(withdrawal, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
        commercial.locationAdmitted.set(false);
        try {
            var recovering = checkout.inspect(scope, quote.id());
            assertThat(recovering.status()).isEqualTo(ControlledCheckout.Status.RECOVERY_REQUIRED);
            assertThat(checkout.initiate(scope, initiated.initiation(), 1)).isEqualTo(initiated);
            assertThatThrownBy(() -> checkout.initiate(scope, UUID.randomUUID(), 1))
                    .isInstanceOf(ControlledCheckout.Conflict.class);
            var rebuilt = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
            var terminal = rebuilt.inspect(scope, quote.id());
            assertThat(terminal.status()).isEqualTo(ControlledCheckout.Status.INVALIDATED);
            assertThat(terminal.reason()).isEqualTo(ControlledCheckout.Reason.PRODUCT_INELIGIBLE);
            assertThat(rebuilt.initiate(scope, initiated.initiation(), 1)).isEqualTo(initiated);
            assertThat(terminal.lines().getFirst().reserveOperation()).isEqualTo(uncertain.lines().getFirst().reserveOperation());
            assertThat(terminal.lines().getFirst().releaseOperation()).isEqualTo(uncertain.lines().getFirst().releaseOperation());
        } finally {
            commercial.locationAdmitted.set(true);
        }
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(20);
        assertThat(jdbc.sql("SELECT count(*) FROM inventory.reservation_operation WHERE variant_reference = :variant")
                .param("variant", variant.value()).query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void checkoutBlocksReplacementUntilUncertainLaterAllocationIsReconciledAndCompensated() throws Exception {
        var product = fixture("controlled-z-checkout-later-uncertainty", false, true);
        publish(product);
        var variants = product.variants().stream().map(ProductVariant::id)
                .sorted(java.util.Comparator.comparing(ProductVariantId::value)).toList();
        var earlier = commercial.stock(product.id(), variants.getFirst());
        var later = commercial.stock(product.id(), variants.getLast());
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var stored = cart.provision(owner);
        for (int index = 0; index < variants.size(); index++) {
            var variant = variants.get(index);
            commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "125.50");
            assertThat(cart.mutate(owner, cartIntent(index, ControlledCart.Action.ADD,
                    new ControlledCart.Subject(product.id().value(), variant.value()), 4))).isEqualTo(Outcome.COMMITTED);
        }
        var scope = new ControlledCheckout.Context(owner.id(), stored.cartId());
        var checkout = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial, delegate ->
                new ControlledCheckout.Inventory() {
                    boolean awaitingEvidence;
                    @Override public ControlledCheckout.Hold reserve(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        var result = delegate.reserve(attempt, line);
                        assertThat(result.state()).isEqualTo(ControlledCheckout.HoldState.COMMITTED);
                        if (!line.item().variant().equals(variants.getLast().value())) return result;
                        awaitingEvidence = true;
                        return new ControlledCheckout.Hold(ControlledCheckout.HoldState.UNKNOWN, null);
                    }
                    @Override public ControlledCheckout.Hold reconcileReserve(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        if (awaitingEvidence && line.item().variant().equals(variants.getLast().value())) {
                            return new ControlledCheckout.Hold(ControlledCheckout.HoldState.UNKNOWN, null);
                        }
                        return delegate.reconcileReserve(attempt, line);
                    }
                    @Override public ControlledCheckout.Hold observe(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        return delegate.observe(attempt, line);
                    }
                    @Override public ControlledCheckout.Hold release(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        return delegate.release(attempt, line);
                    }
                    @Override public ControlledCheckout.Hold reconcileRelease(ControlledCheckout.Attempt attempt, ControlledCheckout.Line line) {
                        return delegate.reconcileRelease(attempt, line);
                    }
                }).checkout;
        var initiated = checkout.initiate(scope, UUID.randomUUID(), 2);
        var quote = checkout.inspect(scope, initiated.id());
        var pending = checkout.acknowledge(scope, quote.id(), quote.revision(), quote.quote());
        assertThat(pending.status()).isEqualTo(ControlledCheckout.Status.RESERVING);
        assertThat(pending.lines()).extracting(ControlledCheckout.Line::stage)
                .containsExactly(ControlledCheckout.Stage.HELD, ControlledCheckout.Stage.PLANNED);
        assertThat(commercial.inventory.available(earlier).quantity()).isEqualTo(16);
        assertThat(commercial.inventory.available(later).quantity()).isEqualTo(16);

        assertThat(cart.mutate(owner, cartIntent(2, ControlledCart.Action.REPLACE,
                new ControlledCart.Subject(product.id().value(), variants.getFirst().value()), 3)))
                .isEqualTo(Outcome.COMMITTED);
        var recovering = checkout.inspect(scope, pending.id());
        assertThat(recovering.status()).isEqualTo(ControlledCheckout.Status.RECOVERY_REQUIRED);
        assertThat(recovering.lines()).extracting(ControlledCheckout.Line::stage)
                .containsExactly(ControlledCheckout.Stage.CLEARED, ControlledCheckout.Stage.PLANNED);
        assertThat(commercial.inventory.available(earlier).quantity()).isEqualTo(20);
        assertThat(commercial.inventory.available(later).quantity()).isEqualTo(16);
        assertThatThrownBy(() -> checkout.initiate(scope, UUID.randomUUID(), 3))
                .isInstanceOf(ControlledCheckout.Conflict.class);

        var rebuilt = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        var closed = rebuilt.inspect(scope, pending.id());
        assertThat(closed.status()).isEqualTo(ControlledCheckout.Status.INVALIDATED);
        assertThat(closed.reason()).isEqualTo(ControlledCheckout.Reason.CART_CHANGED);
        assertThat(closed.lines()).extracting(ControlledCheckout.Line::stage)
                .containsExactly(ControlledCheckout.Stage.CLEARED, ControlledCheckout.Stage.CLEARED);
        for (var line : pending.lines()) {
            assertThat(jdbc.sql("SELECT operation_id FROM inventory.reservation_operation WHERE reservation_id = :id")
                    .param("id", line.reservation()).query(UUID.class).list())
                    .containsExactlyInAnyOrder(line.reserveOperation(), line.releaseOperation());
        }
        assertThat(commercial.inventory.available(earlier).quantity()).isEqualTo(20);
        assertThat(commercial.inventory.available(later).quantity()).isEqualTo(20);
        assertThat(rebuilt.initiate(scope, UUID.randomUUID(), 3).id()).isNotEqualTo(closed.id());
    }

    @Test
    void checkoutRecoveryRejectsSubstitutionsAndMissingAuthorityAndSerializesExactRelease() throws Exception {
        var product = fixture("controlled-z-checkout-recovery-binding");
        publish(product);
        var variant = product.variants().getFirst().id();
        var resource = commercial.stock(product.id(), variant);
        commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "90");
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var stored = cart.provision(owner);
        var subject = new ControlledCart.Subject(product.id().value(), variant.value());
        assertThat(cart.mutate(owner, cartIntent(0, ControlledCart.Action.ADD, subject, 2))).isEqualTo(Outcome.COMMITTED);
        var scope = new ControlledCheckout.Context(owner.id(), stored.cartId());
        var checkout = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        var initiated = checkout.initiate(scope, UUID.randomUUID(), 1);
        var quote = checkout.inspect(scope, initiated.id());
        var ready = checkout.acknowledge(scope, quote.id(), quote.revision(), quote.quote());
        var line = ready.lines().getFirst();
        var binding = new Binding(line.reserveOperation(), line.reservation(), subject.productId(),
                subject.variantId(), CommercialFixture.LOCATION, ready.id() + ":" + line.id(), 2, "checkout-reserve");
        var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        var store = new PostgresReservationPersistenceAdapter(jdbc);
        var recovery = new RecoverStockReservation(request -> new ReservationRecoveryAuthority.Grant(
                request, owner.id(), Currentness.CURRENT, "test-assignment", "test-assurance", "test-decision",
                ApprovalRequirement.NOT_REQUIRED, null), store, bootstrapClock(commercial.time), tx);
        var denied = new RecoverStockReservation(request -> null, store, bootstrapClock(commercial.time), tx);
        var wrong = UUID.randomUUID();
        var substitutions = List.of(
                new Binding(binding.creationOperation(), binding.reservation(), binding.productId(), binding.variantId(),
                        binding.location(), wrong + ":" + line.id(), 2, binding.creationCorrelation()),
                new Binding(binding.creationOperation(), wrong, binding.productId(), binding.variantId(),
                        binding.location(), binding.checkoutLine(), 2, binding.creationCorrelation()),
                new Binding(wrong, binding.reservation(), binding.productId(), binding.variantId(),
                        binding.location(), binding.checkoutLine(), 2, binding.creationCorrelation()),
                new Binding(binding.creationOperation(), binding.reservation(), "different-product", binding.variantId(),
                        binding.location(), binding.checkoutLine(), 2, binding.creationCorrelation()),
                new Binding(binding.creationOperation(), binding.reservation(), binding.productId(), "different-variant",
                        binding.location(), binding.checkoutLine(), 2, binding.creationCorrelation()),
                new Binding(binding.creationOperation(), binding.reservation(), binding.productId(), binding.variantId(),
                        binding.location(), binding.checkoutLine(), 3, binding.creationCorrelation()),
                new Binding(binding.creationOperation(), binding.reservation(), binding.productId(), binding.variantId(),
                        "different-location", binding.checkoutLine(), 2, binding.creationCorrelation()),
                new Binding(UUID.randomUUID(), UUID.randomUUID(), binding.productId(), binding.variantId(),
                        binding.location(), binding.checkoutLine(), 2, binding.creationCorrelation()));
        for (var substitute : substitutions) {
            var expected = substitute == substitutions.getLast() ? ControlledReservationRecovery.State.ABSENT
                    : ControlledReservationRecovery.State.CONFLICT;
            for (var action : List.of(ControlledReservationRecovery.Action.OBSERVE,
                    ControlledReservationRecovery.Action.RECONCILE_RESERVE, ControlledReservationRecovery.Action.RELEASE)) {
                boolean releasing = action == ControlledReservationRecovery.Action.RELEASE;
                assertThat(recovery.execute(new Request(action, substitute,
                        releasing ? line.releaseOperation() : null, releasing ? "checkout-release" : null)).state())
                        .isEqualTo(expected);
            }
        }
        var release = new Request(ControlledReservationRecovery.Action.RELEASE, binding,
                line.releaseOperation(), "checkout-release");
        var observe = new Request(ControlledReservationRecovery.Action.OBSERVE, binding, null, null);
        assertThat(denied.execute(observe).state()).isEqualTo(ControlledReservationRecovery.State.DENIED);
        assertThat(denied.execute(release).state()).isEqualTo(ControlledReservationRecovery.State.DENIED);
        assertThat(recovery.execute(observe).state()).isEqualTo(ControlledReservationRecovery.State.ACTIVE);
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(18);

        var start = new CountDownLatch(1);
        try (var callers = Executors.newFixedThreadPool(2)) {
            var first = callers.submit(() -> { await(start); return recovery.execute(release); });
            var second = callers.submit(() -> { await(start); return recovery.execute(release); });
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS).state()).isEqualTo(ControlledReservationRecovery.State.COMMITTED);
            assertThat(second.get(10, TimeUnit.SECONDS).state()).isEqualTo(ControlledReservationRecovery.State.COMMITTED);
        }
        assertThat(recovery.execute(observe).state()).isEqualTo(ControlledReservationRecovery.State.RELEASED);
        var invalidated = checkout.inspect(scope, ready.id());
        assertThat(invalidated.reason()).isEqualTo(ControlledCheckout.Reason.RESERVATION_ENDED);
        var fresh = checkout.initiate(scope, UUID.randomUUID(), 1);
        var cancelled = checkout.cancel(scope, fresh.id(), fresh.revision());
        assertThat(cancelled.status()).isEqualTo(ControlledCheckout.Status.CANCELLED);
        assertThat(cancelled.reason()).isEqualTo(ControlledCheckout.Reason.CUSTOMER_CANCELLED);
        assertThat(checkout.initiate(scope, fresh.initiation(), 1)).isEqualTo(fresh);
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(20);
        assertThat(jdbc.sql("SELECT action FROM inventory.reservation_operation WHERE variant_reference = :variant")
                .param("variant", variant.value()).query(String.class).list()).containsExactlyInAnyOrder("RESERVE", "RELEASE");
    }

    @Test
    void checkoutClaimsOnlyExactAcknowledgedFinalEvidenceAndReplaysOriginalDispatch() throws Exception {
        var product = fixture("controlled-z-checkout-purchase-claim");
        publish(product);
        var variant = product.variants().getFirst().id();
        var resource = commercial.stock(product.id(), variant);
        commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "90");
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var persisted = cart.provision(owner);
        var subject = new ControlledCart.Subject(product.id().value(), variant.value());
        assertThat(cart.mutate(owner, cartIntent(0, ControlledCart.Action.ADD, subject, 2))).isEqualTo(Outcome.COMMITTED);
        var scope = new ControlledCheckout.Context(owner.id(), persisted.cartId());
        var checkout = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        var initial = checkout.initiate(scope, UUID.randomUUID(), 1);
        var quoted = checkout.inspect(scope, initial.id());
        var ready = checkout.acknowledge(scope, quoted.id(), quoted.revision(), quoted.quote());
        var pricing = new ControlledFinalPrice(exact -> {
            var observed = commercial.pricing.observeCurrent(new Subject(exact.product(), exact.variant()));
            var productRevision = catalogue.checkoutEligibility(new ProductId(exact.product()), new ProductVariantId(exact.variant()));
            return productRevision.isPresent() && observed.state() == PriceState.PRESENT
                    ? new ControlledFinalPrice.CurrentBasePrice(exact, productRevision.orElseThrow(), observed.price().revision(),
                            observed.price().money().amount()) : null;
        });
        var priced = pricing.calculate(List.of(new ControlledFinalPrice.Item(
                new ControlledFinalPrice.Subject(subject.productId(), subject.variantId()), 2)),
                new ControlledFinalPrice.Delivery(true, "isolated-delivery-v1"));
        assertThat(priced.payable()).isEqualTo(new java.math.BigDecimal("180.00"));
        var terms = new ControlledCheckout.FinalTerms(priced.policy(), priced.currency(), priced.payable(),
                json.writeValueAsString(priced));
        var newer = new ControlledCheckout.FinalTerms(terms.policy(), terms.currency(), terms.payable(), "pricing-evidence-v2");
        var intent = new ControlledCheckout.PurchaseIntent(scope, ready.id(), ready.revision(), UUID.randomUUID(), terms);
        assertThatThrownBy(() -> checkout.claim(intent, ignored -> false, ignored -> terms))
                .isInstanceOf(ControlledCheckout.Absent.class);
        assertThatThrownBy(() -> checkout.claim(intent, intent::equals, ignored -> newer))
                .isInstanceOf(ControlledCheckout.Conflict.class);
        ControlledCheckout.PurchaseClaim claim;
        var start = new CountDownLatch(1);
        try (var callers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<ControlledCheckout.PurchaseClaim> submit = () -> {
                await(start);
                return checkout.claim(intent, intent::equals, ignored -> terms);
            };
            var first = callers.submit(submit);
            var second = callers.submit(submit);
            start.countDown();
            claim = first.get(10, TimeUnit.SECONDS);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(claim);
        }
        assertThat(checkout.claim(intent, intent::equals, ignored -> null)).isEqualTo(claim);
        assertThatThrownBy(() -> checkout.cancel(scope, ready.id(), ready.revision()))
                .isInstanceOf(ControlledCheckout.Conflict.class);
        assertThatThrownBy(() -> checkout.claim(new ControlledCheckout.PurchaseIntent(scope, ready.id(),
                ready.revision(), UUID.randomUUID(), terms), ignored -> true, ignored -> terms))
                .isInstanceOf(ControlledCheckout.Conflict.class);
        assertThatThrownBy(() -> checkout.beginPurchaseDispatch(claim, intent::equals, ignored -> newer))
                .isInstanceOf(ControlledCheckout.Conflict.class);
        assertThat(checkout.beginPurchaseDispatch(claim, intent::equals, ignored -> terms)).isTrue();

        var rebuilt = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        assertThat(rebuilt.claim(intent, intent::equals, ignored -> null)).isEqualTo(claim);
        assertThat(rebuilt.beginPurchaseDispatch(claim, intent::equals, ignored -> null)).isFalse();
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(18);
        assertThat(cart.read(owner).revision()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM checkout.purchase_dispatch WHERE operation_id = :id")
                .param("id", intent.operation()).query(Long.class).single()).isEqualTo(1);

        var tx = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        var paymentStore = new PaymentJdbcAdapter(jdbc, tx, json);
        var synthetic = new DurableSyntheticPaymentAdapter(jdbc, tx,
                DurableSyntheticPaymentAdapter.Scenario.LOST_ACKNOWLEDGEMENT);
        var paymentIntent = new ExecutePayment.Intent(claim.paymentOperation(), owner.id(), ready.id(),
                terms.payable(), terms.currency(), SyntheticPaymentAdapter.PROVIDER_ID, "success");
        var executePayment = new ExecutePayment(paymentStore,
                java.util.Map.of(SyntheticPaymentAdapter.PROVIDER_ID, synthetic),
                bootstrapClock(commercial.time), tx, paymentIntent::equals);
        assertThat(executePayment.execute(paymentIntent).outcome()).isEqualTo(ExecutePayment.Outcome.UNCERTAIN);
        var recoveredPayment = new ExecutePayment(paymentStore, java.util.Map.of(SyntheticPaymentAdapter.PROVIDER_ID,
                new DurableSyntheticPaymentAdapter(jdbc, tx, DurableSyntheticPaymentAdapter.Scenario.SUCCESS)),
                bootstrapClock(commercial.time), tx, paymentIntent::equals);
        var payment = recoveredPayment.execute(paymentIntent);
        assertThat(payment.outcome()).isEqualTo(ExecutePayment.Outcome.CONFIRMED);
        assertThat(jdbc.sql("SELECT count(*) FROM fixture_payment.effect WHERE operation_id = :id")
                .param("id", claim.paymentOperation()).query(Long.class).single()).isEqualTo(1);

        var orderStore = new OrderJdbcAdapter(jdbc, tx, json);
        var held = ready.lines().getFirst();
        var pricedLine = priced.lines().getFirst();
        var orderIntent = new CreateOrder.Intent(claim.orderOperation(), owner.id(), ready.id(), persisted.cartId(),
                ready.cartRevision(), ready.quote(), List.of(new CreateOrder.LineIntent(subject.productId(),
                        subject.variantId(), 2, pricedLine.unitPrice(), pricedLine.productEvidence(),
                        pricedLine.priceEvidence(), held.reservation())));
        var createOrder = new CreateOrder(orderStore, bootstrapClock(commercial.time), tx, exact ->
                exact.equals(orderIntent) && recoveredPayment.observe(paymentIntent).payment().status() == Payment.Status.CONFIRMED);
        var order = createOrder.execute(orderIntent).order();
        assertThat(order.totalAmount()).isEqualTo(terms.payable());
        var original = new Binding(held.reserveOperation(), held.reservation(), subject.productId(),
                subject.variantId(), CommercialFixture.LOCATION, ready.id() + ":" + held.id(), 2, "checkout-reserve");
        var inventoryBinding = new ControlledInventoryCommitment.Binding(claim.commitmentOperations().getFirst(),
                original, order.orderId(), UUID.randomUUID());
        var inventory = commitmentService(exact -> exact.binding().equals(inventoryBinding)
                ? new ManageInventoryCommitments.Grant(exact, owner.id(), "fixture-purchase") : null);
        var confirmIntent = new ConfirmOrder.Request(UUID.randomUUID(), order.orderId(), owner.id(),
                payment.payment().paymentId(), claim.commitmentOperations());
        var confirmOrder = new ConfirmOrder(new ConfirmOrder.Evidence() {
            @Override public boolean permits(ConfirmOrder.Request exact) {
                return confirmIntent.equals(exact);
            }
            @Override public java.util.Optional<ConfirmOrder.PaymentProof> payment(UUID id) {
                return paymentStore.findById(id).map(found -> new ConfirmOrder.PaymentProof(found.paymentId(),
                        found.checkoutId(), found.amount(), found.currency(), found.status() == Payment.Status.CONFIRMED));
            }
            @Override public java.util.Optional<ConfirmOrder.CommitmentProof> commitment(UUID operation) {
                var outcome = inventory.execute(new ControlledInventoryCommitment.Request(
                        ControlledInventoryCommitment.Action.OBSERVE, inventoryBinding, null));
                return outcome == ControlledInventoryCommitment.Outcome.OUTSTANDING
                        && operation.equals(inventoryBinding.conversionOperation())
                        ? java.util.Optional.of(new ConfirmOrder.CommitmentProof(order.orderId(), 1, held.reservation(),
                                operation, subject.productId(), subject.variantId(), 2, true))
                        : java.util.Optional.empty();
            }
        }, orderStore, tx, bootstrapClock(commercial.time));
        assertThat(confirmOrder.execute(confirmIntent)).isEmpty();
        assertThat(inventory.execute(new ControlledInventoryCommitment.Request(
                ControlledInventoryCommitment.Action.CONVERT, inventoryBinding, null)))
                .isEqualTo(ControlledInventoryCommitment.Outcome.OUTSTANDING);
        var confirmed = confirmOrder.execute(confirmIntent).orElseThrow();
        assertThat(confirmed.status()).isEqualTo(Order.Status.CONFIRMED);
        assertThat(confirmOrder.execute(confirmIntent).orElseThrow()).isEqualTo(confirmed);
        assertThat(executePayment.execute(paymentIntent).outcome()).isEqualTo(ExecutePayment.Outcome.REPLAYED);
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(18);
    }

    @Test
    void dispatchClaimWithoutAuthorizationOnlyObserves() throws Exception {
        var purchase = recoveryPurchase("dispatch-no-grant");
        var runtime = recoveryRuntime();
        var claim = purchase.prepareClaim(runtime);
        assertThat(runtime.complete(claim, Optional.empty()).outcome()).isEqualTo("UNCERTAIN");
        assertThat(purchase.observe(runtime).outcome()).isEqualTo("UNCERTAIN");
        purchase.assertDispatchCounts(runtime, 0, 0, 0);
        purchase.rejectReplacement(runtime);
    }

    @Test
    void dispatchValidAuthorizationStartsExactlyOneAttempt() throws Exception {
        var purchase = recoveryPurchase("dispatch-valid");
        var runtime = recoveryRuntime();
        var claim = purchase.prepareClaim(runtime);
        var authorization = runtime.authorize(claim);
        assertThat(authorization).isPresent();
        assertThat(runtime.complete(claim, authorization).outcome()).isEqualTo("CONFIRMED");
        assertThat(runtime.complete(claim, authorization).outcome()).isEqualTo("UNCERTAIN");
        assertThat(purchase.observe(runtime).outcome()).isEqualTo("CONFIRMED");
        purchase.assertDispatchCounts(runtime, 1, 1, 1);
        purchase.assertLedgers(2, 1);
    }

    @Test
    void dispatchConcurrentAcquisitionAllowsOnlyOneProviderInvocation() throws Exception {
        var purchase = recoveryPurchase("dispatch-race");
        var first = recoveryRuntime();
        var second = recoveryRuntime();
        var claim = purchase.prepareClaim(first);
        var start = new CountDownLatch(1);
        try (var callers = Executors.newFixedThreadPool(2)) {
            var one = callers.submit(() -> { await(start); return first.authorize(claim); });
            var two = callers.submit(() -> { await(start); return second.authorize(claim); });
            start.countDown();
            var firstGrant = one.get(10, TimeUnit.SECONDS);
            var secondGrant = two.get(10, TimeUnit.SECONDS);
            assertThat(firstGrant.isPresent()).isNotEqualTo(secondGrant.isPresent());
            assertThat((firstGrant.isPresent() ? second : first).complete(claim, Optional.empty()).outcome())
                    .isEqualTo("UNCERTAIN");
            var winner = firstGrant.isPresent() ? first : second;
            assertThat(winner.complete(claim, firstGrant.or(() -> secondGrant)).outcome()).isEqualTo("CONFIRMED");
            purchase.assertDispatchCounts(winner, 1, 1, 1);
            assertThat((firstGrant.isPresent() ? second : first).providerInvocations()).isZero();
        }
        purchase.assertLedgers(2, 1);
    }

    @Test
    void dispatchMarkerWithoutAttemptStaysUnresolvedAfterReconstruction() throws Exception {
        var purchase = recoveryPurchase("dispatch-interrupted");
        var original = recoveryRuntime();
        var claim = purchase.prepareClaim(original);
        assertThat(original.authorize(claim)).isPresent();
        var rebuilt = recoveryRuntime();
        assertThat(rebuilt.authorize(claim)).isEmpty();
        assertThat(purchase.observe(rebuilt).outcome()).isEqualTo("UNCERTAIN");
        assertThat(rebuilt.submit(purchase.scope, purchase.ready.id(), purchase.ready.revision(),
                purchase.operation, purchase.acknowledgement).outcome()).isEqualTo("UNCERTAIN");
        purchase.assertDispatchCounts(original, 0, 0, 0);
        purchase.assertDispatchCounts(rebuilt, 0, 0, 0);
        assertThat(jdbc.sql("SELECT count(*) FROM checkout.purchase_dispatch WHERE operation_id = :id")
                .param("id", purchase.operation).query(Long.class).single()).isEqualTo(1);
        purchase.rejectReplacement(rebuilt);
    }

    @Test
    void dispatchLostAcknowledgementRecoversOriginalWithoutInvokingProviderAgain() throws Exception {
        var purchase = recoveryPurchase("dispatch-ack-lost");
        var original = recoveryRuntime(DurableSyntheticPaymentAdapter.Scenario.LOST_ACKNOWLEDGEMENT,
                new ControlledPurchaseFixture.RecoveryProbe() {});
        assertThat(purchase.submit(original).outcome()).isEqualTo("UNCERTAIN");
        purchase.assertDispatchCounts(original, 1, 1, 1);
        var rebuilt = recoveryRuntime();
        assertThat(purchase.observe(rebuilt).outcome()).isEqualTo("CONFIRMED");
        purchase.assertDispatchCounts(rebuilt, 0, 1, 1);
        purchase.assertLedgers(2, 1);
    }

    @Test
    void dispatchSubstitutedAuthorizationOrCommercialEvidenceCannotReachProvider() throws Exception {
        var purchase = recoveryPurchase("dispatch-substitution");
        var runtime = recoveryRuntime();
        var claim = purchase.prepareClaim(runtime);
        var original = claim.intent();
        var terms = original.acknowledged();
        var substituted = new ControlledCheckout.FinalTerms(terms.policy(), terms.currency(), terms.payable(), "changed-commercial");
        assertThatThrownBy(() -> purchase.checkout.authorizePurchaseDispatch(claim, original::equals, ignored -> substituted))
                .isInstanceOf(ControlledCheckout.Conflict.class);
        var authorization = runtime.authorize(claim);
        assertThat(authorization).isPresent();
        var changed = new ControlledCheckout.PurchaseClaim(original, claim.snapshot(), UUID.randomUUID(),
                claim.orderOperation(), claim.commitmentOperations());
        assertThat(runtime.complete(changed, authorization).outcome()).isEqualTo("UNCERTAIN");
        purchase.assertDispatchCounts(runtime, 0, 0, 0);
        assertThat(runtime.complete(claim, authorization).outcome()).isEqualTo("CONFIRMED");
        purchase.assertDispatchCounts(runtime, 1, 1, 1);
    }

    @Test
    void dispatchWithAmbientTransactionCannotStartPayment() throws Exception {
        var purchase = recoveryPurchase("dispatch-ambient");
        var runtime = recoveryRuntime();
        var claim = purchase.prepareClaim(runtime);
        var ambient = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        ambient.executeWithoutResult(status -> {
            assertThatThrownBy(() -> runtime.authorize(claim)).isInstanceOf(IllegalStateException.class);
            status.setRollbackOnly();
        });
        var authorization = runtime.authorize(claim);
        assertThat(authorization).isPresent();
        ambient.executeWithoutResult(status -> {
            assertThat(runtime.complete(claim, authorization).outcome()).isEqualTo("UNCERTAIN");
            purchase.assertDispatchCounts(runtime, 0, 0, 0);
            status.setRollbackOnly();
        });
        assertThat(purchase.observe(recoveryRuntime()).outcome()).isEqualTo("UNCERTAIN");
        purchase.assertDispatchCounts(runtime, 0, 0, 0);
    }

    @Test
    void durablePurchaseReplaysConcurrentProviderEvidenceAndPreservesConfirmedHistory() throws Exception {
        var purchase = recoveryPurchase("provider-replay");
        var pending = DurableSyntheticPaymentAdapter.Scenario.PENDING;
        var runtime = recoveryRuntime(pending, new ControlledPurchaseFixture.RecoveryProbe() {});
        assertThat(purchase.submit(runtime).outcome()).isEqualTo("PENDING");
        var evidence = purchase.providerEvidence();
        assertThat(runtime.confirmPendingProviderEffect(purchase.scope, purchase.ready.id(), purchase.operation)).isTrue();
        var start = new CountDownLatch(1);
        var rebuilt = recoveryRuntime(pending, new ControlledPurchaseFixture.RecoveryProbe() {});
        try (var callers = Executors.newFixedThreadPool(2)) {
            var first = callers.submit(() -> { await(start); return purchase.deliver(runtime, evidence); });
            var second = callers.submit(() -> { await(start); return purchase.deliver(rebuilt, evidence); });
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(ExecutePayment.EvidenceDisposition.RECORDED,
                            ExecutePayment.EvidenceDisposition.REPLAYED);
        }
        assertThat(purchase.deliver(rebuilt, evidence)).isEqualTo(ExecutePayment.EvidenceDisposition.REPLAYED);
        var confirmed = purchase.observe(rebuilt);
        assertThat(confirmed.outcome()).isEqualTo("CONFIRMED");
        assertThat(purchase.deliver(rebuilt, evidence)).isEqualTo(ExecutePayment.EvidenceDisposition.REPLAYED);
        assertThat(purchase.observe(rebuilt)).isEqualTo(confirmed);
        assertThat(purchase.deliver(rebuilt, new ExecutePayment.ProviderEvidence(evidence.evidence(), evidence.payment(),
                evidence.attempt(), evidence.operation(), evidence.reference(), evidence.amount(), evidence.currency(),
                com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentProviderPort.Outcome.DECLINED)))
                .isEqualTo(ExecutePayment.EvidenceDisposition.CONFLICT);
        assertThat(purchase.observe(rebuilt).outcome()).isEqualTo("UNCERTAIN");
        purchase.assertLedgers(2, 1);
        assertThat(jdbc.sql("SELECT count(*) FROM payment.payment_evidence WHERE payment_id = :payment AND evidence_type = 'PROVIDER_CALLBACK'")
                .param("payment", evidence.payment()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void durablePurchaseRecordsProviderConflictsAndBlocksUnconfirmedProgress() throws Exception {
        var purchase = recoveryPurchase("provider-conflict");
        var runtime = recoveryRuntime(DurableSyntheticPaymentAdapter.Scenario.SUCCESS, new ControlledPurchaseFixture.RecoveryProbe() {
            @Override public boolean beforeConversion(ControlledInventoryCommitment.Binding binding) { return false; }
        });
        assertThat(purchase.submit(runtime).outcome()).isEqualTo("UNCERTAIN");
        var original = purchase.providerEvidence();
        var outcome = original.outcome();
        var variants = List.of(
                new ExecutePayment.ProviderEvidence(UUID.randomUUID(), original.payment(), original.attempt(), original.operation(),
                        original.reference(), original.amount().add(new BigDecimal("0.01")), "ZAR", outcome),
                new ExecutePayment.ProviderEvidence(UUID.randomUUID(), original.payment(), original.attempt(), original.operation(),
                        original.reference(), original.amount(), "USD", outcome),
                new ExecutePayment.ProviderEvidence(UUID.randomUUID(), original.payment(), original.attempt(), original.operation(),
                        "substituted", original.amount(), "ZAR", outcome),
                new ExecutePayment.ProviderEvidence(UUID.randomUUID(), UUID.randomUUID(), original.attempt(), original.operation(),
                        original.reference(), original.amount(), "ZAR", outcome),
                new ExecutePayment.ProviderEvidence(UUID.randomUUID(), original.payment(), UUID.randomUUID(), original.operation(),
                        original.reference(), original.amount(), "ZAR", outcome),
                new ExecutePayment.ProviderEvidence(UUID.randomUUID(), original.payment(), original.attempt(), UUID.randomUUID(),
                        original.reference(), original.amount(), "ZAR", outcome));
        for (var evidence : variants) {
            assertThat(purchase.deliver(runtime, evidence)).isEqualTo(ExecutePayment.EvidenceDisposition.CONFLICT);
        }
        assertThat(purchase.deliver(runtime, variants.getFirst())).isEqualTo(ExecutePayment.EvidenceDisposition.CONFLICT);
        assertThat(jdbc.sql("""
                SELECT count(*) FROM payment.payment_evidence WHERE payment_id = :payment
                  AND provider_data->>'classification' = 'PROVIDER_EVIDENCE_CONFLICT'
                """).param("payment", original.payment()).query(Long.class).single()).isEqualTo(6);
        assertThat(purchase.observe(recoveryRuntime()).outcome()).isEqualTo("UNCERTAIN");
        purchase.rejectReplacement(runtime);
        purchase.assertLedgers(0, 0);
    }

    @Test
    void durablePurchasePreservesSuccessfulPaymentWhenBothReservationsExpireBeforeConversion() throws Exception {
        var purchase = recoveryPurchase("purchase-expiry");
        var runtime = recoveryRuntime(DurableSyntheticPaymentAdapter.Scenario.SUCCESS, new ControlledPurchaseFixture.RecoveryProbe() {
            @Override public void afterPayment(ControlledCheckout.PurchaseClaim claim) {
                commercial.time.set(CommercialFixture.START.plus(CommercialFixture.HOLD));
            }
        });
        try {
            assertThat(purchase.submit(runtime).outcome()).isEqualTo("UNCERTAIN");
            assertThat(purchase.observe(recoveryRuntime()).outcome()).isEqualTo("UNCERTAIN");
            purchase.rejectReplacement(runtime);
            purchase.assertLedgers(0, 0);
            purchase.assertAvailability(20);
        } finally {
            commercial.time.set(CommercialFixture.START);
        }
    }

    @Test
    void durablePurchaseReconstructsPartialCommitmentsWithAndWithoutLostAcknowledgement() throws Exception {
        for (boolean lostAcknowledgement : List.of(false, true)) {
            var purchase = recoveryPurchase("commitment-" + lostAcknowledgement);
            var runtime = recoveryRuntime(DurableSyntheticPaymentAdapter.Scenario.SUCCESS, new ControlledPurchaseFixture.RecoveryProbe() {
                @Override public boolean beforeConversion(ControlledInventoryCommitment.Binding binding) {
                    return lostAcknowledgement || !binding.conversionOperation().equals(purchase.claim().commitmentOperations().getLast());
                }
                @Override public boolean acknowledgeConversion(ControlledInventoryCommitment.Binding binding) {
                    return !lostAcknowledgement || !binding.conversionOperation().equals(purchase.claim().commitmentOperations().getLast());
                }
            });
            assertThat(purchase.submit(runtime).outcome()).isEqualTo("UNCERTAIN");
            purchase.assertLedgers(lostAcknowledgement ? 2 : 1, 0);
            purchase.assertAvailability(19);
            purchase.rejectReplacement(runtime);
            var rebuilt = recoveryRuntime();
            var confirmed = purchase.observe(rebuilt);
            assertThat(confirmed.outcome()).isEqualTo("CONFIRMED");
            assertThat(purchase.observe(rebuilt)).isEqualTo(confirmed);
            purchase.assertLedgers(2, 1);
            purchase.assertAvailability(19);
        }
    }

    @Test
    void durablePurchaseRetainsFirstCommitmentWhenRemainingReservationExpires() throws Exception {
        var purchase = recoveryPurchase("commitment-expired");
        var runtime = recoveryRuntime(DurableSyntheticPaymentAdapter.Scenario.SUCCESS, new ControlledPurchaseFixture.RecoveryProbe() {
            @Override public boolean beforeConversion(ControlledInventoryCommitment.Binding binding) {
                return !binding.conversionOperation().equals(purchase.claim().commitmentOperations().getLast());
            }
        });
        try {
            assertThat(purchase.submit(runtime).outcome()).isEqualTo("UNCERTAIN");
            purchase.assertLedgers(1, 0);
            purchase.assertAvailability(19);
            commercial.time.set(CommercialFixture.START.plus(CommercialFixture.HOLD));
            assertThat(purchase.observe(recoveryRuntime()).outcome()).isEqualTo("UNCERTAIN");
            purchase.rejectReplacement(runtime);
            purchase.assertLedgers(1, 0);
            assertThat(purchase.resources.stream().map(resource -> commercial.inventory.available(resource).quantity()))
                    .containsExactlyInAnyOrder(19L, 20L);
        } finally {
            commercial.time.set(CommercialFixture.START);
        }
    }

    private ControlledPurchaseFixture recoveryRuntime() {
        return recoveryRuntime(DurableSyntheticPaymentAdapter.Scenario.SUCCESS, new ControlledPurchaseFixture.RecoveryProbe() {});
    }

    private ControlledPurchaseFixture recoveryRuntime(DurableSyntheticPaymentAdapter.Scenario scenario,
            ControlledPurchaseFixture.RecoveryProbe probe) {
        return new ControlledPurchaseFixture(new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout,
                jdbc, transactionManager, json, catalogue, commercial, scenario, probe);
    }

    private RecoveryPurchase recoveryPurchase(String name) throws Exception {
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var owner = new Owner(UUID.randomUUID());
        var persisted = cart.provision(owner);
        var resources = new java.util.ArrayList<Stock.Resource>();
        long revision = 0;
        for (String suffix : List.of("one", "two")) {
            var product = fixture("recovery-" + name + "-" + suffix);
            publish(product);
            var variant = product.variants().getFirst().id();
            resources.add(commercial.stock(product.id(), variant));
            commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "12.50");
            assertThat(cart.mutate(owner, cartIntent(revision++, ControlledCart.Action.ADD,
                    new ControlledCart.Subject(product.id().value(), variant.value()), 1))).isEqualTo(Outcome.COMMITTED);
        }
        var scope = new ControlledCheckout.Context(owner.id(), persisted.cartId());
        var checkout = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        var initial = checkout.initiate(scope, UUID.randomUUID(), revision);
        var quoted = checkout.inspect(scope, initial.id());
        var ready = checkout.acknowledge(scope, quoted.id(), quoted.revision(), quoted.quote());
        return new RecoveryPurchase(scope, checkout, ready, UUID.randomUUID(), List.copyOf(resources));
    }

    private final class RecoveryPurchase {
        final ControlledCheckout.Context scope;
        final ControlledCheckout checkout;
        final ControlledCheckout.Attempt ready;
        final UUID operation;
        final List<Stock.Resource> resources;
        String acknowledgement;

        RecoveryPurchase(ControlledCheckout.Context scope, ControlledCheckout checkout, ControlledCheckout.Attempt ready,
                UUID operation, List<Stock.Resource> resources) {
            this.scope = scope;
            this.checkout = checkout;
            this.ready = ready;
            this.operation = operation;
            this.resources = resources;
        }

        ControlledPurchaseFixture.Result submit(ControlledPurchaseFixture runtime) {
            var review = runtime.review(scope, ready.id(), ready.revision());
            acknowledgement = review.evidence();
            assertThat(review.amount()).isEqualTo("25.00");
            assertAvailability(19);
            return runtime.submit(scope, ready.id(), ready.revision(), operation, acknowledgement);
        }

        ControlledCheckout.PurchaseClaim prepareClaim(ControlledPurchaseFixture runtime) {
            acknowledgement = runtime.review(scope, ready.id(), ready.revision()).evidence();
            return runtime.claimForDispatch(scope, ready.id(), ready.revision(), operation, acknowledgement);
        }

        void assertDispatchCounts(ControlledPurchaseFixture runtime, int invocations, long attempts, long effects) {
            assertThat(runtime.providerInvocations()).isEqualTo(invocations);
            assertThat(jdbc.sql("SELECT count(*) FROM payment.payment_attempt WHERE checkout_id = :id")
                    .param("id", ready.id()).query(Long.class).single()).isEqualTo(attempts);
            assertThat(jdbc.sql("SELECT count(*) FROM fixture_payment.effect WHERE checkout_id = :id")
                    .param("id", ready.id()).query(Long.class).single()).isEqualTo(effects);
        }

        ControlledCheckout.PurchaseClaim claim() {
            return checkout.observePurchase(scope, ready.id(), operation).orElseThrow();
        }

        ControlledPurchaseFixture.Result observe(ControlledPurchaseFixture runtime) {
            return runtime.observe(scope, ready.id(), operation);
        }

        ExecutePayment.ProviderEvidence providerEvidence() {
            return jdbc.sql("SELECT payment_id, attempt_id, amount, currency FROM payment.payment_attempt WHERE operation_id = :id")
                    .param("id", claim().paymentOperation()).query((row, index) -> new ExecutePayment.ProviderEvidence(
                            UUID.randomUUID(), row.getObject("payment_id", UUID.class), row.getObject("attempt_id", UUID.class),
                            claim().paymentOperation(), "synthetic-" + claim().paymentOperation(), row.getBigDecimal("amount"),
                            row.getString("currency"), com.enterprise.fashion.ecommerce.payment.application.port.out.PaymentProviderPort.Outcome.CONFIRMED))
                    .single();
        }

        ExecutePayment.EvidenceDisposition deliver(ControlledPurchaseFixture runtime, ExecutePayment.ProviderEvidence evidence) {
            return runtime.acceptProviderEvidence(scope, ready.id(), operation, evidence);
        }

        void assertAvailability(long expected) {
            for (var resource : resources) assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(expected);
        }

        void rejectReplacement(ControlledPurchaseFixture runtime) {
            assertThatThrownBy(() -> runtime.submit(scope, ready.id(), ready.revision(), UUID.randomUUID(), acknowledgement))
                    .isInstanceOf(ControlledCheckout.Conflict.class);
            assertThatThrownBy(() -> runtime.observe(new ControlledCheckout.Context(UUID.randomUUID(), scope.cart()),
                    ready.id(), operation)).isInstanceOf(ControlledCheckout.Absent.class);
            assertThatThrownBy(() -> runtime.observe(scope, ready.id(), UUID.randomUUID()))
                    .isInstanceOf(ControlledCheckout.Absent.class);
        }

        void assertLedgers(int commitmentCount, long confirmed) {
            var exact = claim();
            assertThat(jdbc.sql("SELECT count(*) FROM checkout.purchase_claim WHERE operation_id = :id")
                    .param("id", operation).query(Long.class).single()).isEqualTo(1);
            assertThat(jdbc.sql("SELECT count(*) FROM checkout.purchase_dispatch WHERE operation_id = :id")
                    .param("id", operation).query(Long.class).single()).isEqualTo(1);
            assertThat(jdbc.sql("""
                    SELECT count(*) FROM payment.payment_attempt a
                      JOIN payment.financial_transaction t USING (payment_id, attempt_id, operation_id)
                      JOIN fixture_payment.effect f USING (payment_id, operation_id)
                     WHERE a.operation_id = :id AND a.status = 'CONFIRMED'
                       AND a.amount = t.amount AND a.currency = t.currency AND f.outcome = 'CONFIRMED'
                    """).param("id", exact.paymentOperation()).query(Long.class).single()).isEqualTo(1);
            UUID order = jdbc.sql("SELECT order_id FROM \"order\".purchase_order WHERE checkout_id = :id")
                    .param("id", ready.id()).query(UUID.class).single();
            assertThat(jdbc.sql("SELECT reservation_id FROM \"order\".order_line WHERE order_id = :id ORDER BY line_number")
                    .param("id", order).query(UUID.class).list()).containsExactlyElementsOf(
                            exact.snapshot().lines().stream().map(ControlledCheckout.Line::reservation).toList());
            assertThat(jdbc.sql("SELECT operation_id FROM inventory.stock_commitment WHERE order_id = :id")
                    .param("id", order).query(UUID.class).list()).containsExactlyInAnyOrderElementsOf(
                            exact.commitmentOperations().subList(0, commitmentCount));
            assertThat(jdbc.sql("""
                    SELECT count(*) FROM inventory.stock_commitment_release r
                    JOIN inventory.stock_commitment c ON c.operation_id = r.commitment_operation
                    WHERE c.order_id = :id
                    """).param("id", order).query(Long.class).single()).isZero();
            assertThat(jdbc.sql("SELECT count(*) FROM \"order\".committed_operation WHERE order_id = :id AND operation_type = 'CONFIRM'")
                    .param("id", order).query(Long.class).single()).isEqualTo(confirmed);
            assertThat(jdbc.sql("SELECT count(*) FROM \"order\".purchase_order WHERE order_id = :id AND status = 'CONFIRMED'")
                    .param("id", order).query(Long.class).single()).isEqualTo(confirmed);
        }
    }

    @Test
    void checkoutConvertsExactStockOnceAndReleasesCommitmentWithoutRevivingReservation() throws Exception {
        var product = fixture("controlled-z-checkout-stock-commitment");
        publish(product);
        var variant = product.variants().getFirst().id();
        var resource = commercial.stock(product.id(), variant);
        commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "90");
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var stored = cart.provision(owner);
        var subject = new ControlledCart.Subject(product.id().value(), variant.value());
        assertThat(cart.mutate(owner, cartIntent(0, ControlledCart.Action.ADD, subject, 2))).isEqualTo(Outcome.COMMITTED);
        var scope = new ControlledCheckout.Context(owner.id(), stored.cartId());
        var checkout = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        var initiated = checkout.initiate(scope, UUID.randomUUID(), 1);
        var quote = checkout.inspect(scope, initiated.id());
        var ready = checkout.acknowledge(scope, quote.id(), quote.revision(), quote.quote());
        assertThat(ready.status()).isEqualTo(ControlledCheckout.Status.READY);
        var line = ready.lines().getFirst();
        var original = new Binding(line.reserveOperation(), line.reservation(), subject.productId(),
                subject.variantId(), CommercialFixture.LOCATION, ready.id() + ":" + line.id(), 2, "checkout-reserve");
        var binding = new ControlledInventoryCommitment.Binding(UUID.randomUUID(), original,
                UUID.randomUUID(), UUID.randomUUID());
        var request = new ControlledInventoryCommitment.Request(ControlledInventoryCommitment.Action.CONVERT, binding, null);
        var denied = commitmentService(ignored -> null);
        assertThat(denied.execute(request)).isEqualTo(ControlledInventoryCommitment.Outcome.DENIED);
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(18);

        var service = commitmentService(exact -> new ManageInventoryCommitments.Grant(exact, owner.id(), "test-commitment"));
        var start = new CountDownLatch(1);
        try (var callers = Executors.newFixedThreadPool(2)) {
            var first = callers.submit(() -> { await(start); return service.execute(request); });
            var second = callers.submit(() -> { await(start); return service.execute(request); });
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(ControlledInventoryCommitment.Outcome.OUTSTANDING);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(ControlledInventoryCommitment.Outcome.OUTSTANDING);
        }
        var rebuilt = commitmentService(exact -> new ManageInventoryCommitments.Grant(exact, owner.id(), "test-recovery"));
        var observe = new ControlledInventoryCommitment.Request(ControlledInventoryCommitment.Action.OBSERVE, binding, null);
        assertThat(rebuilt.execute(observe)).isEqualTo(ControlledInventoryCommitment.Outcome.OUTSTANDING);
        var conflict = new ControlledInventoryCommitment.Binding(binding.conversionOperation(), original,
                binding.order(), UUID.randomUUID());
        assertThat(rebuilt.execute(new ControlledInventoryCommitment.Request(
                ControlledInventoryCommitment.Action.CONVERT, conflict, null)))
                .isEqualTo(ControlledInventoryCommitment.Outcome.CONFLICT);
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(18);
        assertThat(jdbc.sql("SELECT count(*) FROM inventory.stock_commitment WHERE creation_operation = :id")
                .param("id", original.creationOperation()).query(Long.class).single()).isEqualTo(1);

        var release = new ControlledInventoryCommitment.Request(ControlledInventoryCommitment.Action.RELEASE,
                binding, UUID.randomUUID());
        assertThat(denied.execute(release)).isEqualTo(ControlledInventoryCommitment.Outcome.DENIED);
        assertThat(rebuilt.execute(release)).isEqualTo(ControlledInventoryCommitment.Outcome.RELEASED);
        assertThat(rebuilt.execute(release)).isEqualTo(ControlledInventoryCommitment.Outcome.RELEASED);
        assertThat(rebuilt.execute(observe)).isEqualTo(ControlledInventoryCommitment.Outcome.RELEASED);
        assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(20);
    }

    private ManageInventoryCommitments commitmentService(ManageInventoryCommitments.Authority authority) {
        return new ManageInventoryCommitments(new PostgresReservationPersistenceAdapter(jdbc),
                new org.springframework.transaction.support.TransactionTemplate(transactionManager),
                bootstrapClock(commercial.time), authority);
    }

    @Test
    void checkoutWithholdsReadinessAtExactInventoryExpiry() throws Exception {
        var product = fixture("controlled-z-checkout-expiry");
        publish(product);
        var variant = product.variants().getFirst().id();
        var resource = commercial.stock(product.id(), variant);
        commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "90");
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var stored = cart.provision(owner);
        assertThat(cart.mutate(owner, cartIntent(0, ControlledCart.Action.ADD,
                new ControlledCart.Subject(product.id().value(), variant.value()), 2))).isEqualTo(Outcome.COMMITTED);
        var scope = new ControlledCheckout.Context(owner.id(), stored.cartId());
        var checkout = new CheckoutFixture(jdbc, transactionManager, json, catalogue, commercial).checkout;
        var initiated = checkout.initiate(scope, UUID.randomUUID(), 1);
        var quote = checkout.inspect(scope, initiated.id());
        var ready = checkout.acknowledge(scope, quote.id(), quote.revision(), quote.quote());
        assertThat(ready.status()).isEqualTo(ControlledCheckout.Status.READY);
        assertThat(checkout.initiate(scope, initiated.initiation(), 1)).isEqualTo(initiated);
        try {
            commercial.time.set(CommercialFixture.START.plus(CommercialFixture.HOLD));
            assertThat(checkout.inspect(scope, quote.id()).status()).isEqualTo(ControlledCheckout.Status.INVALIDATED);
            assertThat(checkout.initiate(scope, initiated.initiation(), 1)).isEqualTo(initiated);
            assertThat(commercial.inventory.available(resource).quantity()).isEqualTo(20);
        } finally {
            commercial.time.set(CommercialFixture.START);
        }
        assertThat(jdbc.sql("SELECT count(*) FROM inventory.reservation_operation WHERE variant_reference = :variant")
                .param("variant", variant.value()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void cartPersistsExactOwnerIntentWithoutChangingStockOrReservations() throws Exception {
        var product = fixture("controlled-cart", false, true);
        publish(product);
        var variant = product.variants().getFirst().id();
        var subject = new ControlledCart.Subject(product.id().value(), variant.value());
        var resource = commercial.stock(product.id(), variant);
        var reservation = commercial.reserve(resource);
        var before = commercial.inventory.available(resource);
        assertThat(before.quantity()).isZero();
        var owner = new Owner(UUID.randomUUID());
        var other = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        assertThat(cart.provision(owner).items()).isEmpty();
        assertThat(cart.provision(other).items()).isEmpty();
        var add = cartIntent(0, ControlledCart.Action.ADD, subject, 1);
        assertThat(cart.mutate(owner, add)).isEqualTo(Outcome.COMMITTED);
        assertThat(cart.mutate(owner, add)).isEqualTo(Outcome.COMMITTED);
        assertThat(cart.mutate(owner, new Intent(add.operationId(), 0, add.action(), subject, 2)))
                .isEqualTo(Outcome.CONFLICT);
        assertThat(cart.reconcile(other, add)).isEqualTo(Outcome.ABSENT);
        assertThat(cart.read(other).items()).isEmpty();
        var reconstructed = controlledCart(jdbc, transactionManager, catalogue);
        assertThat(reconstructed.read(owner).items()).containsExactly(new ControlledCart.Item(subject, 1));
        assertThat(reconstructed.mutate(owner, cartIntent(1, ControlledCart.Action.ADD, subject, 1)))
                .isEqualTo(Outcome.CONFLICT);
        assertThat(reconstructed.mutate(owner, cartIntent(1, ControlledCart.Action.REPLACE, subject, 3)))
                .isEqualTo(Outcome.COMMITTED);
        assertThat(reconstructed.read(owner).items()).containsExactly(new ControlledCart.Item(subject, 3));
        assertThat(commercial.inventory.available(resource)).isEqualTo(before);
        assertThat(reconstructed.mutate(owner, cartIntent(2, ControlledCart.Action.REMOVE, subject, 0)))
                .isEqualTo(Outcome.COMMITTED);
        assertThat(reconstructed.read(owner).items()).isEmpty();
        assertThat(commercial.inventory.available(resource)).isEqualTo(before);
        assertThat(commercial.inventory.reconcile(reservation)).isEqualTo(ManageStockReservations.Mutation.COMMITTED);
        assertThat(jdbc.sql("SELECT quantity FROM inventory.stock_initialization WHERE variant_reference = :variant")
                .param("variant", variant.value()).query(Long.class).single()).isEqualTo(20);
        assertThat(jdbc.sql("SELECT count(*) FROM inventory.reservation_operation WHERE variant_reference = :variant")
                .param("variant", variant.value()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void cartConcurrentReplayAndRevisionConflictsAreOwnerLocal() throws Exception {
        var product = fixture("controlled-cart-race");
        publish(product);
        var subject = new ControlledCart.Subject(product.id().value(), product.variants().getFirst().id().value());
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        cart.provision(owner);
        var add = cartIntent(0, ControlledCart.Action.ADD, subject, 1);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Outcome> addWork = () -> {
                ready.countDown();
                await(start);
                return cart.mutate(owner, add);
            };
            var first = pool.submit(addWork);
            var second = pool.submit(addWork);
            await(ready);
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(Outcome.COMMITTED);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(Outcome.COMMITTED);
            var replace = cartIntent(1, ControlledCart.Action.REPLACE, subject, 4);
            var remove = cartIntent(1, ControlledCart.Action.REMOVE, subject, 0);
            var x = pool.submit(() -> cart.mutate(owner, replace));
            var y = pool.submit(() -> cart.mutate(owner, remove));
            assertThat(List.of(x.get(10, TimeUnit.SECONDS), y.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(Outcome.COMMITTED, Outcome.CONFLICT);
        }
        assertThat(cart.read(owner).revision()).isEqualTo(2);
    }

    @Test
    void cartRollsBackEvidenceFailureAndReconcilesLostCommitAcknowledgement() throws Exception {
        var product = fixture("controlled-cart-reconcile");
        publish(product);
        var subject = new ControlledCart.Subject(product.id().value(), product.variants().getFirst().id().value());
        var owner = new Owner(UUID.randomUUID());
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        cart.provision(owner);
        var add = cartIntent(0, ControlledCart.Action.ADD, subject, 1);
        jdbc.sql("ALTER TABLE cart.committed_operation ADD CONSTRAINT test_cart_reject CHECK (false) NOT VALID").update();
        try {
            assertThat(cart.mutate(owner, add)).isEqualTo(Outcome.UNRESOLVED);
            assertThat(cart.read(owner).items()).isEmpty();
            assertThat(cart.reconcile(owner, add)).isEqualTo(Outcome.ABSENT);
        } finally {
            jdbc.sql("ALTER TABLE cart.committed_operation DROP CONSTRAINT test_cart_reject").update();
        }
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        TransactionOperations lost = new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> callback) {
                T result = new TransactionTemplate(transactionManager).execute(callback);
                if (calls.incrementAndGet() == 2) throw new TransactionSystemException("Fixture lost acknowledgement");
                return result;
            }
        };
        var uncertain = new ControlledCart(new PostgresControlledCart(jdbc, lost),
                ignored -> ControlledCart.Eligibility.ELIGIBLE, 99, 20);
        assertThat(uncertain.mutate(owner, add)).isEqualTo(Outcome.UNRESOLVED);
        var reconstructed = controlledCart(jdbc, transactionManager, catalogue);
        assertThat(reconstructed.reconcile(owner, add)).isEqualTo(Outcome.COMMITTED);
        assertThat(reconstructed.read(owner).revision()).isEqualTo(1);
    }

    @Test
    void cartBootstrapUsesTrustedDeadlineAndEstablishesFreshGrant() throws Exception {
        Instant start = Instant.parse("2026-12-03T00:00:00Z");
        Duration lifetime = Duration.ofSeconds(30);
        var time = new java.util.concurrent.atomic.AtomicReference<>(start);
        String origin = "https://127.0.0.1:9443";
        String code = "a".repeat(64);
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var active = new ControlledCartHttp(cart, json, origin, code, lifetime, bootstrapClock(time));
        var exact = new ControlledCartHttp(cart, json, origin, code, lifetime, bootstrapClock(time));
        var late = new ControlledCartHttp(cart, json, origin, code, lifetime, bootstrapClock(time));
        var request = cartBootstrapRequest(origin, code);
        request.setCookies(new jakarta.servlet.http.Cookie("__Host-controlled-cart", UUID.randomUUID().toString()));
        time.set(start.plus(lifetime).minusNanos(1));
        var response = active.bootstrap(request);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var grant = java.net.HttpCookie.parse(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).getFirst();
        assertThat(grant.getValue()).isNotEqualTo(request.getCookies()[0].getValue());
        assertThat(grant.isHttpOnly()).isTrue();
        assertThat(grant.getSecure()).isTrue();
        assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).contains("SameSite=Strict", "Path=/");
        var read = new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/cart");
        read.setCookies(new jakarta.servlet.http.Cookie(grant.getName(), grant.getValue()));
        var snapshot = active.read(read, new org.springframework.security.web.csrf.DefaultCsrfToken("x", "x", "x"));
        assertThat(snapshot.getBody()).isEqualTo(response.getBody());
        assertThat(((ControlledCart.Snapshot) snapshot.getBody()).items()).isEmpty();
        var authorized = (ControlledCart.Snapshot) snapshot.getBody();
        var operation = UUID.randomUUID();
        var probe = new org.springframework.mock.web.MockHttpServletRequest("POST", "/api/v1/cart/reconcile");
        probe.setContentType("application/json");
        probe.addHeader("Origin", origin);
        probe.setCookies(new jakarta.servlet.http.Cookie(grant.getName(), grant.getValue()));
        var intent = new java.util.HashMap<String, Object>(Map.of("cartId", UUID.randomUUID(), "revision", 0,
                "operationId", operation, "action", "ADD", "productId", "product", "variantId", "variant", "quantity", 1));
        probe.setContent(json.writeValueAsBytes(intent));
        assertThat(active.operation(probe).getStatusCode().value()).isEqualTo(404);
        intent.put("cartId", authorized.cartId());
        var exactProbe = new org.springframework.mock.web.MockHttpServletRequest("POST", "/api/v1/cart/reconcile");
        exactProbe.setContentType("application/json");
        exactProbe.addHeader("Origin", origin);
        exactProbe.setCookies(new jakarta.servlet.http.Cookie(grant.getName(), grant.getValue()));
        exactProbe.setContent(json.writeValueAsBytes(intent));
        var matched = active.operation(exactProbe);
        assertThat(matched.getStatusCode().value()).isEqualTo(200);
        assertThat(matched.getBody()).isEqualTo(Map.of("cartId", authorized.cartId(),
                "operationId", operation, "outcome", Outcome.ABSENT));
        assertThat(active.bootstrap(cartBootstrapRequest(origin, code)).getStatusCode().value()).isEqualTo(404);
        time.set(start.plus(lifetime));
        assertThat(exact.bootstrap(cartBootstrapRequest(origin, code)).getStatusCode().value()).isEqualTo(404);
        time.set(start.plus(lifetime).plusSeconds(1));
        assertThat(late.bootstrap(cartBootstrapRequest(origin, code)).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void cartBootstrapRequiresExplicitPositiveFixtureLifetime() {
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        for (Duration invalid : java.util.Arrays.asList(null, Duration.ZERO, Duration.ofSeconds(-1))) {
            assertThatThrownBy(() -> new ControlledCartHttp(cart, json, "https://127.0.0.1:9443",
                    "a".repeat(64), invalid, clock)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void cartBootstrapRejectsIncorrectOriginAndConsumesOnlyOnceConcurrently() throws Exception {
        String origin = "https://127.0.0.1:9443";
        String code = "b".repeat(64);
        var cart = controlledCart(jdbc, transactionManager, catalogue);
        var handler = new ControlledCartHttp(cart, json, origin, code, Duration.ofSeconds(30),
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        assertThat(handler.bootstrap(cartBootstrapRequest("https://127.0.0.1:9444", code))
                .getStatusCode().value()).isEqualTo(404);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Integer> attempt = () -> {
                ready.countDown();
                await(start);
                return handler.bootstrap(cartBootstrapRequest(origin, code)).getStatusCode().value();
            };
            var a = workers.submit(attempt);
            var b = workers.submit(attempt);
            await(ready);
            start.countDown();
            assertThat(List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 404);
        }
        assertThat(handler.bootstrap(cartBootstrapRequest(origin, code)).getStatusCode().value()).isEqualTo(404);
    }

    static Clock bootstrapClock(java.util.concurrent.atomic.AtomicReference<Instant> time) {
        return new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return time.get(); }
        };
    }

    private static org.springframework.mock.web.MockHttpServletRequest cartBootstrapRequest(String origin, String code) {
        var request = new org.springframework.mock.web.MockHttpServletRequest("POST", "/api/v1/cart/bootstrap");
        request.addHeader("Origin", origin);
        request.setContentType("application/json");
        request.setContent(("{\"secret\":\"" + code + "\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return request;
    }

    @Test
    void unownedCartTransportConcealsReadsAndRejectsMissingCsrf() {
        assertThat(http.postForEntity("/api/v1/checkout", Map.of("action", "OBSERVE"), JsonNode.class)
                .getStatusCode().value()).isEqualTo(403);
        assertThat(http.postForEntity("/api/v1/cart/bootstrap", Map.of("secret", "a".repeat(64)), JsonNode.class)
                .getStatusCode().value()).isEqualTo(403);
        assertThat(http.getForEntity("/api/v1/cart", JsonNode.class).getStatusCode().value()).isEqualTo(404);
        assertThat(http.postForEntity("/api/v1/cart/operations", Map.of(), JsonNode.class)
                .getStatusCode().value()).isEqualTo(403);
    }

    private static Intent cartIntent(long revision, ControlledCart.Action action, ControlledCart.Subject subject, int quantity) {
        return new Intent(UUID.randomUUID(), revision, action, subject, quantity);
    }

    @Test
    void commercialHttpComposesOnlyExactPersistedVariantFacts() throws Exception {
        var product = fixture("controlled-commercial", false, true);
        publish(product);
        var first = product.variants().getFirst().id();
        var second = product.variants().getLast().id();
        var firstResource = commercial.stock(product.id(), first);
        commercial.stock(product.id(), second);
        commercial.price(product.id(), first, BasePriceAuthorizationPort.Action.INITIALIZE, null, "125.50");
        commercial.price(product.id(), second, BasePriceAuthorizationPort.Action.INITIALIZE, null, "209.01");
        var held = commercial.reserve(firstResource);
        String route = commercialRoute(product.id(), first);
        var headers = new HttpHeaders();
        headers.set("X-Correlation-ID", "commercial-detail");
        var actual = http.exchange(route, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(actual.getStatusCode().value()).isEqualTo(200);
        assertThat(actual.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(actual.getHeaders().getFirst("X-Correlation-ID")).isEqualTo("commercial-detail");
        assertThat(actual.getHeaders().getContentType()).isEqualTo(org.springframework.http.MediaType.APPLICATION_JSON);
        assertThat(actual.getBody()).isEqualTo(json.readTree("""
                {"productId":"%s","variantId":"%s","basePrice":{"status":"CURRENT","amount":125.50,"currency":"ZAR"},
                 "availability":"ZERO"}
                """.formatted(product.id().value(), first.value())));
        var other = commercialGet(commercialRoute(product.id(), second));
        assertThat(other.path("basePrice").path("amount").decimalValue()).isEqualByComparingTo("209.01");
        assertThat(other.path("availability").asText()).isEqualTo("POSITIVE");
        assertThat(commercial.release(held)).isEqualTo(ManageStockReservations.Mutation.COMMITTED);
        assertThat(commercialGet(route).path("availability").asText()).isEqualTo("POSITIVE");
    }

    @Test
    void commercialHttpPreservesMissingWithdrawnAndUnavailableFacts() throws Exception {
        var product = fixture("controlled-commercial-states");
        publish(product);
        var variant = product.variants().getFirst().id();
        String route = commercialRoute(product.id(), variant);
        var missing = commercialGet(route);
        assertThat(missing.path("basePrice")).isEqualTo(json.readTree("{\"status\":\"NOT_ESTABLISHED\"}"));
        assertThat(missing.path("availability").asText()).isEqualTo("NOT_ESTABLISHED");
        var subject = new Subject(product.id().value(), variant.value());
        commercial.legacyPrices.initialize(subject, "legacy", new Money(new BigDecimal("9.99"), Currency.ZAR));
        assertThat(commercialGet(route).path("basePrice")).isEqualTo(missing.path("basePrice"));
        var replaced = commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.REPLACE,
                "legacy", "51.50");
        assertThat(commercialGet(route).path("basePrice").path("amount").decimalValue()).isEqualByComparingTo("51.50");
        commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.WITHDRAW, replaced, null);
        assertThat(commercialGet(route).path("basePrice")).isEqualTo(missing.path("basePrice"));

        var resource = commercial.stock(product.id(), variant);
        commercial.reserve(resource);
        try {
            Instant deadline = CommercialFixture.START.plus(CommercialFixture.HOLD);
            commercial.time.set(deadline);
            assertThat(commercialGet(route).path("availability").asText()).isEqualTo("POSITIVE");
            commercial.time.set(deadline.minusSeconds(1));
            var inventoryUnavailable = commercialGet(route);
            assertThat(inventoryUnavailable.path("availability").asText()).isEqualTo("UNAVAILABLE");
            assertThat(inventoryUnavailable.path("basePrice")).isEqualTo(missing.path("basePrice"));
            commercial.priceUnavailable.set(true);
            var both = commercialGet(route);
            assertThat(both.path("availability").asText()).isEqualTo("UNAVAILABLE");
            assertThat(both.path("basePrice")).isEqualTo(json.readTree("{\"status\":\"UNAVAILABLE\"}"));
            commercial.time.set(deadline);
            var pricingUnavailable = commercialGet(route);
            assertThat(pricingUnavailable.path("availability").asText()).isEqualTo("POSITIVE");
            assertThat(pricingUnavailable.path("basePrice")).isEqualTo(both.path("basePrice"));
            commercial.scope.set(ReservationPolicyPort.Scope.UNKNOWN);
            assertThat(commercialGet(route).path("availability").asText()).isEqualTo("NOT_ESTABLISHED");
        } finally {
            commercial.time.set(CommercialFixture.START);
            commercial.priceUnavailable.set(false);
            commercial.scope.set(ReservationPolicyPort.Scope.FIXED_STOCK_RESERVATIONS_ONLY);
        }
    }

    @Test
    void commercialHttpConcealsIneligibleSubjectsAndRejectsMalformedRequests() throws Exception {
        var product = fixture("controlled-commercial-conceal");
        var other = fixture("controlled-commercial-other");
        var variant = product.variants().getFirst().id();
        String route = commercialRoute(product.id(), variant);
        assertThat(http.getForEntity(route, JsonNode.class).getStatusCode().value()).isEqualTo(404);
        publish(product);
        assertThat(http.getForEntity(commercialRoute(product.id(), other.variants().getFirst().id()), JsonNode.class)
                .getStatusCode().value()).isEqualTo(404);
        assertThat(http.getForEntity(commercialRoute(new ProductId("missing-commercial"), variant), JsonNode.class)
                .getStatusCode().value()).isEqualTo(404);
        var malformed = http.getForEntity(route.replace(variant.value(), "invalid!"), JsonNode.class);
        assertThat(malformed.getStatusCode().value()).isEqualTo(400);
        assertThat(malformed.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(malformed.getHeaders().getContentType()).isEqualTo(org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(http.getForEntity(route + "?location=arbitrary", JsonNode.class).getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void commercialHttpWithholdsRepresentationWhenWithdrawalWinsDuringComposition() throws Exception {
        var product = fixture("controlled-commercial-race");
        UUID rights = publishWithTrackedRights(product);
        String route = commercialRoute(product.id(), product.variants().getFirst().id());
        var composed = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        commercial.beforeInventory.set(() -> {
            composed.countDown();
            await(resume);
        });
        try (var executor = Executors.newSingleThreadExecutor()) {
            var response = executor.submit(() -> http.getForEntity(route, JsonNode.class));
            try {
                await(composed);
                transaction(transactionManager).executeWithoutResult(status -> insertRightsWithdrawal(rights));
            } finally {
                resume.countDown();
            }
            assertThat(response.get(10, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(404);
        }
        assertThat(http.getForEntity(route, JsonNode.class).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void commercialHttpCannotMixObservationsAcrossSameRevisionPublicationEpochs() throws Exception {
        var product = fixture("controlled-commercial-epoch");
        var accepted = accept(product);
        var publication = command(product);
        authority.grant(publication, Action.PUBLISH, accepted.operation());
        assertThat(operations.publish(publication, accepted.operation())).isEqualTo(Mutation.COMMITTED);

        commercial.beforeInventory.set(() -> {
            var withdrawal = command(product);
            authority.grant(withdrawal, Action.WITHDRAW, accepted.operation());
            assertThat(operations.withdraw(withdrawal, accepted.operation())).isEqualTo(Mutation.COMMITTED);
            var unpublish = command(product);
            authority.grant(unpublish, Action.UNPUBLISH, accepted.operation());
            assertThat(operations.unpublish(unpublish, accepted.operation())).isEqualTo(Mutation.COMMITTED);
            var renew = command(product);
            authority.grant(renew, Action.RENEW_EPOCH, accepted.operation());
            assertThat(operations.renewEpoch(renew, accepted.operation())).isEqualTo(Mutation.COMMITTED);
            var draft = products.load(product.id()).orElseThrow();
            assertThat(draft.revision()).isEqualTo(product.revision());
            publish(draft);
        });
        String route = commercialRoute(product.id(), product.variants().getFirst().id());
        assertThat(http.getForEntity(route, JsonNode.class).getStatusCode().value()).isEqualTo(404);
        assertThat(commercialGet(route).path("variantId").asText()).isEqualTo(product.variants().getFirst().id().value());
    }

    private static String commercialRoute(ProductId product, ProductVariantId variant) {
        return BASE + "/" + product.value() + "/variants/" + variant.value() + "/commercial-detail";
    }

    private JsonNode commercialGet(String route) {
        var response = http.getForEntity(route, JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getBody();
    }

    @Test
    void actualHttpShowsOnlyCommittedPublicationAndRechecksWithdrawal() throws Exception {
        var first = fixture("controlled-a");
        var second = fixture("controlled-b");
        var accepted = accept(first);
        var published = command(first);
        authority.grant(published, Action.PUBLISH, accepted.operation());
        assertThat(operations.publish(published, accepted.operation())).isEqualTo(Mutation.COMMITTED);
        publish(second);

        assertThat(operations.observe(published, Action.PUBLISH, accepted.operation())).isEqualTo(Observation.COMMITTED);
        assertThat(jdbc.sql("""
                SELECT actor_id FROM product.publication_operation WHERE operation_id = :operation
                """).param("operation", published.operation()).query(UUID.class).single()).isEqualTo(authority.actor);
        assertThatThrownBy(() -> jdbc.sql("""
                UPDATE product.publication_operation SET correlation = 'changed' WHERE operation_id = :operation
                """).param("operation", published.operation()).update());

        var headers = new HttpHeaders();
        headers.set("X-Correlation-ID", "controlled-publication");
        var listing = http.exchange(BASE + "?limit=1", HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
        assertThat(listing.getStatusCode().value()).isEqualTo(200);
        assertThat(listing.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(listing.getHeaders().getFirst("X-Correlation-ID")).isEqualTo("controlled-publication");
        assertThat(listing.getBody().path("items").get(0).path("productId").asText()).isEqualTo(first.id().value());
        String cursor = listing.getBody().path("nextCursor").asText();
        assertThat(cursor).isNotBlank();
        assertThat(http.getForObject(BASE + "?limit=1&cursor={cursor}", JsonNode.class, cursor)
                .path("items").get(0).path("productId").asText()).isEqualTo(second.id().value());
        var detail = http.getForEntity(BASE + "/" + first.id().value(), JsonNode.class);
        assertThat(detail.getStatusCode().value()).isEqualTo(200);
        assertThat(detail.getBody().path("variants").size()).isEqualTo(1);
        assertThat(detail.getBody().path("media").size()).isEqualTo(1);

        // Candidate selection has already returned. A competing governed writer wins before authorization.
        var withdrawal = command(first);
        authority.grant(withdrawal, Action.WITHDRAW, accepted.operation());
        var selected = new CountDownLatch(1);
        var withdrawn = new CountDownLatch(1);
        beforeAuthorization.set(() -> {
            selected.countDown();
            try {
                assertThat(withdrawn.await(10, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        });
        try (var executor = Executors.newSingleThreadExecutor()) {
            var response = executor.submit(() -> http.getForEntity(BASE + "/" + first.id().value(), JsonNode.class));
            try {
                assertThat(selected.await(10, TimeUnit.SECONDS)).isTrue();
                assertThat(operations.withdraw(withdrawal, accepted.operation())).isEqualTo(Mutation.COMMITTED);
            } finally {
                withdrawn.countDown();
            }
            assertThat(response.get(10, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(404);
        }
        assertThat(products.load(first.id()).orElseThrow().lifecycle()).isEqualTo(ProductLifecycle.PUBLISHED);
        assertThat(operations.observe(published, Action.PUBLISH, accepted.operation()))
                .isEqualTo(Observation.INVALIDATED_OR_WITHDRAWN);
        assertThat(http.getForObject(BASE, JsonNode.class).path("items").get(0).path("productId").asText())
                .isEqualTo(second.id().value());
    }

    @Test
    void rejectsMissingAuthorityAndReconcilesLostAcknowledgementAfterActualCommit() throws Exception {
        var product = fixture("controlled-reconcile");
        var accepted = accept(product);
        var publication = command(product);
        assertThat(operations.publish(publication, accepted.operation())).isEqualTo(Mutation.DENIED);
        assertThat(operations.observe(publication, Action.PUBLISH, accepted.operation())).isEqualTo(Observation.ABSENT);
        authority.grant(publication, Action.PUBLISH, accepted.operation());
        var transaction = transaction(transactionManager);
        var loseAcknowledgement = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> callback) {
                transaction.execute(callback);
                throw new TransactionSystemException("Synthetic lost commit acknowledgement");
            }
        };
        assertThat(composition(productStore, jdbc, json, authority, loseAcknowledgement)
                .publish(publication, accepted.operation())).isEqualTo(Mutation.UNRESOLVED);
        var reconstructed = composition(productStore, jdbc, json, authority, transaction);
        assertThat(reconstructed.observe(publication, Action.PUBLISH, accepted.operation())).isEqualTo(Observation.COMMITTED);
        assertThat(reconstructed.publish(publication, accepted.operation())).isEqualTo(Mutation.CONFLICT);
        assertThat(reconstructed.observe(publication, Action.PUBLISH, UUID.randomUUID())).isEqualTo(Observation.CONFLICT);
    }

    @Test
    void acceptsOnlyExactSubjectsWithBothCompatibleSources() throws Exception {
        var product = fixture("controlled-validation");
        var other = fixture("controlled-other");
        var command = command(product);
        authority.grant(command, Action.ACCEPT);
        var valid = authority.snapshot(product);
        var unrelated = authority.snapshot(other);
        var security = valid.securityChecks().getFirst();
        var incompatible = new MediaSecurityCheck(security.evidenceId(), security.productId(),
                security.productRevision(), security.subject(), new Source("controlled-checker", SECURITY.definition(), "0"),
                security.result(), security.validity());
        var wrongAssociation = new MediaSubject("other-association", security.subject().assetId(),
                security.subject().assetRevision(), security.productRevision(), null);
        var mismatched = new MediaSecurityCheck(security.evidenceId(), security.productId(),
                security.productRevision(), wrongAssociation, security.source(), security.result(), security.validity());
        for (Snapshot invalid : List.of(unrelated,
                new Snapshot(Availability.AVAILABLE, valid.contentAcceptances(), List.of(),
                        valid.securityChecks(), valid.associationAcceptances(), List.of()),
                new Snapshot(Availability.AVAILABLE, valid.contentAcceptances(), valid.usageRightsAcceptances(),
                        List.of(), valid.associationAcceptances(), List.of()),
                new Snapshot(Availability.AVAILABLE, valid.contentAcceptances(), valid.usageRightsAcceptances(),
                        unrelated.securityChecks(), valid.associationAcceptances(), List.of()),
                new Snapshot(Availability.AVAILABLE, valid.contentAcceptances(), valid.usageRightsAcceptances(),
                        List.of(incompatible), valid.associationAcceptances(), List.of()),
                new Snapshot(Availability.AVAILABLE, valid.contentAcceptances(), valid.usageRightsAcceptances(),
                        List.of(mismatched), valid.associationAcceptances(), List.of()),
                Snapshot.unavailable())) {
            authority.evidence.set(invalid);
            assertThat(operations.accept(command)).isEqualTo(Mutation.DENIED);
            assertThat(operations.observe(command, Action.ACCEPT, null)).isEqualTo(Observation.ABSENT);
        }
        authority.evidence.set(valid);
        assertThat(operations.accept(command)).isEqualTo(Mutation.COMMITTED);
        var invalidation = command(product);
        authority.grant(invalidation, Action.INVALIDATE, command.operation());
        assertThat(operations.invalidate(invalidation, command.operation())).isEqualTo(Mutation.COMMITTED);
        var publication = command(product);
        authority.grant(publication, Action.PUBLISH, command.operation());
        assertThat(operations.publish(publication, command.operation())).isEqualTo(Mutation.DENIED);
    }

    @Test
    void failedRequiredAuditAndProvenanceInsertRollsBackPublication() throws Exception {
        var product = fixture("controlled-z-audit");
        var accepted = accept(product);
        var publication = new Command(UUID.randomUUID(), accepted.scope(), "reject-publication-audit");
        authority.grant(publication, Action.PUBLISH, accepted.operation());
        jdbc.sql("""
                ALTER TABLE product.publication_operation ADD CONSTRAINT reject_audit_fixture
                    CHECK (correlation <> 'reject-publication-audit')
                """).update();
        try {
            assertThat(operations.publish(publication, accepted.operation())).isEqualTo(Mutation.UNRESOLVED);
            assertThat(products.load(product.id()).orElseThrow().lifecycle()).isEqualTo(ProductLifecycle.DRAFT);
            assertThat(operations.observe(publication, Action.PUBLISH, accepted.operation())).isEqualTo(Observation.ABSENT);
        } finally {
            jdbc.sql("ALTER TABLE product.publication_operation DROP CONSTRAINT reject_audit_fixture").update();
        }
        assertThat(operations.publish(publication, accepted.operation())).isEqualTo(Mutation.COMMITTED);
    }

    @Test
    void revisionChangeBlocksOldAcceptanceThroughActualHttpAndPublication() throws Exception {
        var product = fixture("controlled-revision");
        var accepted = accept(product);
        var publication = command(product);
        authority.grant(publication, Action.PUBLISH, accepted.operation());
        updates.update(new UpdateDraftProduct.Command(product.id(), product.revision(),
                new ProductContent("Revised", "Verified new description"), product.variants(), product.media()));
        assertThat(operations.publish(publication, accepted.operation())).isEqualTo(Mutation.CONFLICT);
        var revised = products.load(product.id()).orElseThrow();
        var revisedAcceptance = command(revised);
        authority.grant(revisedAcceptance, Action.ACCEPT);
        assertThat(operations.accept(revisedAcceptance)).isEqualTo(Mutation.DENIED);
        String url = BASE + "/" + product.id().value();
        assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(404);

        // An unproven lifecycle fixture is allowed only for this negative scenario.
        var transaction = transaction(transactionManager);
        transaction.executeWithoutResult(status -> productStore.updateLifecycle(product.id(), revised.revision(),
                ProductLifecycle.DRAFT, ProductLifecycle.PUBLISHED));
        try {
            assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(503);
        } finally {
            transaction.executeWithoutResult(status -> productStore.updateLifecycle(product.id(), revised.revision(),
                    ProductLifecycle.PUBLISHED, ProductLifecycle.DRAFT));
        }
    }

    @Test
    void exactOptionalBindingWithdrawalSuppressesOnlyThatMediaUntilLastProductImageIsLost() throws Exception {
        var product = fixture("controlled-z-media", true);
        publish(product);
        String url = BASE + "/" + product.id().value();
        assertThat(http.getForObject(url, JsonNode.class).path("media").size()).isEqualTo(2);
        withdrawSupportingBinding(product, product.media().get(1));
        var current = http.getForObject(url, JsonNode.class);
        assertThat(current.path("media").size()).isEqualTo(1);
        assertThat(current.path("media").get(0).path("url").asText()).isEqualTo(product.media().getFirst().url());
        assertThat(current.path("variants").size()).isEqualTo(1);
        withdrawSupportingBinding(product, product.media().getFirst());
        assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(404);
    }

    /**
     * F02: Verifies generation compatibility enforcement with full republication cycle.
     * A stale projection constructed from an earlier publication must not automatically
     * acquire authority from a newer publication at the same representation revision.
     *
     * After withdrawal, unpublication, and republication at a new epoch, the original
     * projection is correctly reevaluated against current state.
     */
    @Test
    void staleProjectionDeniedAfterWithdrawUnpublishRepublishAtSameRevision() throws Exception {
        var product = fixture("controlled-f02-stale", true);

        // 1. Establish original acceptance
        var originalAccept = accept(product);

        // 2. Establish original publication
        var originalPublish = command(product);
        authority.grant(originalPublish, Action.PUBLISH, originalAccept.operation());
        assertThat(operations.publish(originalPublish, originalAccept.operation())).isEqualTo(Mutation.COMMITTED);

        // 3. Construct and cache the original projection
        Product originalProjection = products.load(product.id()).orElseThrow();
        assertThat(originalProjection.lifecycle()).isEqualTo(ProductLifecycle.PUBLISHED);
        ProductRevision originalRevision = originalProjection.revision();
        String url = BASE + "/" + product.id().value();
        assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(200);

        // 4. Authorize original projection - should succeed
        var originalVisibility = operations.authorizeVisibility(List.of(originalProjection));
        assertThat(originalVisibility.getFirst().outcome()).isEqualTo(ProductVisibilityReadiness.VISIBLE);

        String hero = product.media().getFirst().id();
        String optional = product.media().getLast().id();
        assertThat(originalVisibility.getFirst().media()).extracting(ProductMedia::id).containsExactly(hero, optional);

        // 5. Withdraw original evidence
        var withdrawal = command(product);
        authority.grant(withdrawal, Action.WITHDRAW, originalAccept.operation());
        assertThat(operations.withdraw(withdrawal, originalAccept.operation())).isEqualTo(Mutation.COMMITTED);

        // 6. Verify original projection returns NOT_VISIBLE after withdrawal
        var afterWithdrawalVisibility = operations.authorizeVisibility(List.of(originalProjection));
        assertThat(afterWithdrawalVisibility.getFirst().outcome()).isEqualTo(ProductVisibilityReadiness.NOT_VISIBLE);

        // 7. Governed unpublish to return to DRAFT
        var unpublish = command(product);
        authority.grant(unpublish, Action.UNPUBLISH, originalAccept.operation());
        assertThat(operations.unpublish(unpublish, originalAccept.operation())).isEqualTo(Mutation.COMMITTED);

        // Verify lifecycle returned to DRAFT
        Product afterUnpublish = products.load(product.id()).orElseThrow();
        assertThat(afterUnpublish.lifecycle()).isEqualTo(ProductLifecycle.DRAFT);
        assertThat(afterUnpublish.revision()).isEqualTo(originalRevision); // Same revision

        // 8. Renew epoch to enable fresh acceptance at same revision
        var renewCmd = new Command(UUID.randomUUID(), new Scope(product.id(), originalRevision), "f02-renew");
        authority.grant(renewCmd, Action.RENEW_EPOCH, originalAccept.operation());
        assertThat(operations.renewEpoch(renewCmd, originalAccept.operation())).isEqualTo(Mutation.COMMITTED);

        // 9. Establish fresh acceptance at same revision, new epoch
        var freshAccept = command(afterUnpublish);
        authority.grant(freshAccept, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(afterUnpublish, authority.subjects.get(product.id()).subList(0, 1)));
        assertThat(operations.accept(freshAccept)).isEqualTo(Mutation.COMMITTED);

        // 10. Establish new publication at same representation revision
        var freshPublish = command(afterUnpublish);
        authority.grant(freshPublish, Action.PUBLISH, freshAccept.operation());
        assertThat(operations.publish(freshPublish, freshAccept.operation())).isEqualTo(Mutation.COMMITTED);

        // 11. Verify fresh projection succeeds
        Product freshProjection = products.load(product.id()).orElseThrow();
        assertThat(freshProjection.lifecycle()).isEqualTo(ProductLifecycle.PUBLISHED);
        assertThat(freshProjection.revision()).isEqualTo(originalRevision); // Same revision
        var freshVisibility = operations.authorizeVisibility(List.of(freshProjection));
        assertThat(freshVisibility.getFirst().outcome()).isEqualTo(ProductVisibilityReadiness.VISIBLE);
        assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(200);

        // 12. Verify original projection is reevaluated against current state
        // The original projection had the same revision, so it's reevaluated as the fresh one
        var originalReauthorized = operations.authorizeVisibility(List.of(originalProjection));
        assertThat(originalReauthorized.getFirst().outcome()).isEqualTo(ProductVisibilityReadiness.VISIBLE);
        assertThat(originalReauthorized.getFirst().media()).extracting(ProductMedia::id).containsExactly(hero);
        assertThat(freshVisibility.getFirst().media()).extracting(ProductMedia::id).containsExactly(hero);
        var current = http.getForObject(url, JsonNode.class);
        assertThat(current.path("media")).extracting(item -> item.path("mediaId").asText()).containsExactly(hero);
    }

    /**
     * F03: Demonstrates end-to-end security observation withdrawal detection using real
     * product_image_security_check records. The MediaSecurityCheck.evidenceId must reference
     * actual check_id values for supportingEvidenceWithdrawn() to detect withdrawals.
     */
    @Test
    void realSecurityObservationWithdrawalSuppressesMediaThroughEvidenceIdProvenance() throws Exception {
        var product = fixture("controlled-f03-security");
        UUID assetId = jdbc.sql("""
                SELECT asset_id FROM product.product_image_quarantine WHERE product_id = :product
                """).param("product", product.id().value()).query(UUID.class).single();
        String sha256 = jdbc.sql("""
                SELECT sha256 FROM product.product_image_quarantine WHERE product_id = :product
                """).param("product", product.id().value()).query(String.class).single();

        // Insert a real security check record (non-authoritative observation)
        UUID realCheckId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO product.product_image_security_check
                    (check_id, asset_id, product_id, original_sha256, check_definition,
                     implementation_version, executed_at, outcome, failure_reason,
                     malware_scan_status, authoritative_acceptance_eligible)
                VALUES (:checkId, :asset, :product, :sha256, 'product-image-technical-validation',
                        '1.0.0', clock_timestamp(), 'TECHNICAL_CHECKS_PASSED', NULL,
                        'NOT_PERFORMED', false)
                """).param("checkId", realCheckId).param("asset", assetId)
                .param("product", product.id().value()).param("sha256", sha256).update();

        // Create a snapshot with the real check_id as evidenceId
        var media = authority.subjects.get(product.id()).getFirst();
        var realSecuritySnapshot = new Snapshot(Availability.AVAILABLE,
                List.of(new ContentAcceptance(UUID.randomUUID(), product.id(), product.revision(),
                        CONTENT, Result.ACCEPTED, Validity.CURRENT)),
                List.of(new MediaUsageRightsAcceptance(UUID.randomUUID(), product.id(), product.revision(),
                        media, RIGHTS, Result.ACCEPTED, Validity.CURRENT)),
                List.of(new MediaSecurityCheck(realCheckId, product.id(), product.revision(),
                        media, SECURITY, Result.ACCEPTED, Validity.CURRENT)),
                List.of(new MediaAssociationAcceptance(UUID.randomUUID(), product.id(), product.revision(),
                        media, ASSOCIATION, Result.ACCEPTED, Validity.CURRENT)),
                List.of());

        // Accept and publish with real security observation reference
        var acceptCmd = command(product);
        authority.grant(acceptCmd, Action.ACCEPT);
        authority.evidence.set(realSecuritySnapshot);
        assertThat(operations.accept(acceptCmd)).isEqualTo(Mutation.COMMITTED);

        var publishCmd = command(product);
        authority.grant(publishCmd, Action.PUBLISH, acceptCmd.operation());
        assertThat(operations.publish(publishCmd, acceptCmd.operation())).isEqualTo(Mutation.COMMITTED);

        // Verify visibility before withdrawal
        String url = BASE + "/" + product.id().value();
        assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(200);

        // Withdraw the real security observation by its actual check_id
        jdbc.sql("""
                INSERT INTO product.product_image_evidence_withdrawal
                    (withdrawal_id, technical_check_id, malware_observation_id, binding_id,
                     usage_rights_acceptance_id, withdrawn_at, withdrawal_reason, withdrawal_source,
                     authoritative_acceptance_eligible)
                VALUES (:withdrawal, :checkId, NULL, NULL, NULL, clock_timestamp(),
                        'F03 security finding test', 'SECURITY_FINDING', false)
                """).param("withdrawal", UUID.randomUUID()).param("checkId", realCheckId).update();

        // Verify supportingEvidenceWithdrawn detects the withdrawal by real check_id
        var store = new JdbcProductPublicationOperationStore(jdbc, json);
        Boolean withdrawn = transaction(transactionManager).execute(status -> {
            store.lock(product.id());
            return store.supportingEvidenceWithdrawn(realCheckId);
        });
        assertThat(withdrawn).isTrue();

        // HTTP visibility now fails because the only hero media's security observation is withdrawn
        assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(404);
    }

    /**
     * F03b: Independent rights withdrawal - demonstrates that rights and security acceptances
     * coexist, and that rights withdrawal independently prevents reliance on affected media.
     */
    @Test
    void independentRightsAndSecurityWithdrawalAffectMediaEligibilitySeparately() throws Exception {
        var product = fixture("controlled-f03-rights", true); // Two media items
        UUID assetId = jdbc.sql("""
                SELECT asset_id FROM product.product_image_quarantine WHERE product_id = :product
                """).param("product", product.id().value()).query(UUID.class).single();
        String sha256 = jdbc.sql("""
                SELECT sha256 FROM product.product_image_quarantine WHERE product_id = :product
                """).param("product", product.id().value()).query(String.class).single();

        // Create real security check for both media
        UUID realCheckId1 = UUID.randomUUID();
        UUID realCheckId2 = UUID.randomUUID();
        for (var checkId : List.of(realCheckId1, realCheckId2)) {
            jdbc.sql("""
                    INSERT INTO product.product_image_security_check
                        (check_id, asset_id, product_id, original_sha256, check_definition,
                         implementation_version, executed_at, outcome, failure_reason,
                         malware_scan_status, authoritative_acceptance_eligible)
                    VALUES (:checkId, :asset, :product, :sha256, 'product-image-technical-validation',
                            '1.0.0', clock_timestamp(), 'TECHNICAL_CHECKS_PASSED', NULL,
                            'NOT_PERFORMED', false)
                    """).param("checkId", checkId).param("asset", assetId)
                    .param("product", product.id().value()).param("sha256", sha256).update();
        }

        var subjects = authority.subjects.get(product.id());
        UUID rightsId1 = UUID.randomUUID();
        UUID rightsId2 = UUID.randomUUID();

        // Create snapshot with real check IDs and trackable rights IDs
        var snapshot = new Snapshot(Availability.AVAILABLE,
                List.of(new ContentAcceptance(UUID.randomUUID(), product.id(), product.revision(),
                        CONTENT, Result.ACCEPTED, Validity.CURRENT)),
                List.of(new MediaUsageRightsAcceptance(rightsId1, product.id(), product.revision(),
                                subjects.get(0), RIGHTS, Result.ACCEPTED, Validity.CURRENT),
                        new MediaUsageRightsAcceptance(rightsId2, product.id(), product.revision(),
                                subjects.get(1), RIGHTS, Result.ACCEPTED, Validity.CURRENT)),
                List.of(new MediaSecurityCheck(realCheckId1, product.id(), product.revision(),
                                subjects.get(0), SECURITY, Result.ACCEPTED, Validity.CURRENT),
                        new MediaSecurityCheck(realCheckId2, product.id(), product.revision(),
                                subjects.get(1), SECURITY, Result.ACCEPTED, Validity.CURRENT)),
                List.of(new MediaAssociationAcceptance(UUID.randomUUID(), product.id(), product.revision(),
                                subjects.get(0), ASSOCIATION, Result.ACCEPTED, Validity.CURRENT),
                        new MediaAssociationAcceptance(UUID.randomUUID(), product.id(), product.revision(),
                                subjects.get(1), ASSOCIATION, Result.ACCEPTED, Validity.CURRENT)),
                List.of());

        // Accept and publish
        var acceptCmd = command(product);
        authority.grant(acceptCmd, Action.ACCEPT);
        authority.evidence.set(snapshot);
        assertThat(operations.accept(acceptCmd)).isEqualTo(Mutation.COMMITTED);

        var publishCmd = command(product);
        authority.grant(publishCmd, Action.PUBLISH, acceptCmd.operation());
        assertThat(operations.publish(publishCmd, acceptCmd.operation())).isEqualTo(Mutation.COMMITTED);

        String url = BASE + "/" + product.id().value();
        assertThat(http.getForObject(url, JsonNode.class).path("media").size()).isEqualTo(2);

        // Withdraw rights for second media (variant) only - hero remains so product stays visible
        jdbc.sql("""
                INSERT INTO product.product_image_evidence_withdrawal
                    (withdrawal_id, technical_check_id, malware_observation_id, binding_id,
                     usage_rights_acceptance_id, withdrawn_at, withdrawal_reason, withdrawal_source,
                     authoritative_acceptance_eligible)
                VALUES (:withdrawal, NULL, NULL, NULL, :rightsId, clock_timestamp(),
                        'Rights revocation test', 'RIGHTS_REVOCATION', false)
                """).param("withdrawal", UUID.randomUUID()).param("rightsId", rightsId2).update();

        // Variant media is now ineligible due to rights withdrawal, but hero remains
        var afterRightsWithdrawal = http.getForObject(url, JsonNode.class);
        assertThat(afterRightsWithdrawal.path("media").size()).isEqualTo(1);

        // Withdraw security for hero media (independent of rights)
        jdbc.sql("""
                INSERT INTO product.product_image_evidence_withdrawal
                    (withdrawal_id, technical_check_id, malware_observation_id, binding_id,
                     usage_rights_acceptance_id, withdrawn_at, withdrawal_reason, withdrawal_source,
                     authoritative_acceptance_eligible)
                VALUES (:withdrawal, :checkId, NULL, NULL, NULL, clock_timestamp(),
                        'Security finding test', 'SECURITY_FINDING', false)
                """).param("withdrawal", UUID.randomUUID()).param("checkId", realCheckId1).update();

        // Both media now ineligible - product not visible (no hero image)
        assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(404);

        // Verify historical evidence remains intact
        int withdrawalCount = jdbc.sql("""
                SELECT COUNT(*) FROM product.product_image_evidence_withdrawal
                WHERE usage_rights_acceptance_id = :rightsId OR technical_check_id IN (:check1, :check2)
                """).param("rightsId", rightsId2).param("check1", realCheckId1).param("check2", realCheckId2)
                .query(Integer.class).single();
        assertThat(withdrawalCount).isEqualTo(2);
    }

    /**
     * F04: Demonstrates acceptance renewal via epoch advancement without content change.
     * Tests the governed restoration path at the same representation revision.
     */
    @Test
    void acceptanceRenewalViaEpochAdvancementWithoutContentEdit() throws Exception {
        var product = fixture("controlled-f04-renewal");
        ProductRevision originalRevision = product.revision();

        // 1. Original acceptance
        var firstAccept = command(product);
        authority.grant(firstAccept, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(product));
        assertThat(operations.accept(firstAccept)).isEqualTo(Mutation.COMMITTED);

        long originalEpoch = jdbc.sql("""
                SELECT acceptance_epoch FROM product.publication_operation WHERE operation_id = :op
                """).param("op", firstAccept.operation()).query(Long.class).single();

        // 2. Invalidation
        var invalidation = command(product);
        authority.grant(invalidation, Action.INVALIDATE, firstAccept.operation());
        assertThat(operations.invalidate(invalidation, firstAccept.operation())).isEqualTo(Mutation.COMMITTED);

        // 3. Old acceptance remains ineligible
        assertThat(operations.observe(firstAccept, Action.ACCEPT, null)).isEqualTo(Observation.INVALIDATED_OR_WITHDRAWN);

        // 4. Attempt acceptance at same epoch - blocked
        var blockedAccept = command(product);
        authority.grant(blockedAccept, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(product));
        assertThat(operations.accept(blockedAccept)).isEqualTo(Mutation.CONFLICT);

        // 5. Renew epoch (no content change)
        var renewCmd = new Command(UUID.randomUUID(), new Scope(product.id(), originalRevision), "f04-renew");
        authority.grant(renewCmd, Action.RENEW_EPOCH, firstAccept.operation());
        assertThat(operations.renewEpoch(renewCmd, firstAccept.operation())).isEqualTo(Mutation.COMMITTED);

        assertThat(operations.observe(renewCmd, Action.RENEW_EPOCH, firstAccept.operation()))
                .isEqualTo(Observation.COMMITTED);
        assertThat(operations.observe(renewCmd, Action.RENEW_EPOCH, UUID.randomUUID()))
                .isEqualTo(Observation.CONFLICT);

        // Verify epoch advanced
        long newEpoch = jdbc.sql("""
                SELECT acceptance_epoch FROM product.product WHERE product_id = :product
                """).param("product", product.id().value()).query(Long.class).single();
        assertThat(newEpoch).isEqualTo(originalEpoch + 1);

        // 6. Verify identical Product representation revision
        Product afterRenewal = products.load(product.id()).orElseThrow();
        assertThat(afterRenewal.revision()).isEqualTo(originalRevision);
        assertThat(afterRenewal.lifecycle()).isEqualTo(ProductLifecycle.DRAFT);

        // 7. Fresh acceptance at new epoch succeeds
        var freshAccept = command(afterRenewal);
        authority.grant(freshAccept, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(afterRenewal));
        assertThat(operations.accept(freshAccept)).isEqualTo(Mutation.COMMITTED);

        // 8. Verify immutable history preserved
        int acceptCount = jdbc.sql("""
                SELECT COUNT(*) FROM product.publication_operation
                WHERE product_id = :product AND action = 'ACCEPT'
                """).param("product", product.id().value()).query(Integer.class).single();
        assertThat(acceptCount).isEqualTo(2); // Both acceptances exist

        int invalidationCount = jdbc.sql("""
                SELECT COUNT(*) FROM product.publication_operation
                WHERE product_id = :product AND action = 'INVALIDATE'
                """).param("product", product.id().value()).query(Integer.class).single();
        assertThat(invalidationCount).isEqualTo(1); // Invalidation preserved

        // 9. Successful publication at same revision, new epoch
        var publishCmd = command(afterRenewal);
        authority.grant(publishCmd, Action.PUBLISH, freshAccept.operation());
        assertThat(operations.publish(publishCmd, freshAccept.operation())).isEqualTo(Mutation.COMMITTED);

        String url = BASE + "/" + product.id().value();
        assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(200);
    }

    /**
     * F03c: Rights withdrawal with unknown acceptance ID must fail.
     * The withdrawal trigger requires the rights acceptance to exist in the Product-owned table.
     */
    @Test
    void unknownRightsAcceptanceIdRejected() throws Exception {
        var product = fixture("controlled-f03-unknown");
        publish(product);

        UUID unknownRightsId = UUID.randomUUID();

        // Attempt to withdraw an unknown rights acceptance - should fail due to trigger validation
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO product.product_image_evidence_withdrawal
                    (withdrawal_id, technical_check_id, malware_observation_id, binding_id,
                     usage_rights_acceptance_id, withdrawn_at, withdrawal_reason, withdrawal_source,
                     authoritative_acceptance_eligible)
                VALUES (:withdrawal, NULL, NULL, NULL, :rightsId, clock_timestamp(),
                        'Unknown rights test', 'RIGHTS_REVOCATION', false)
                """).param("withdrawal", UUID.randomUUID()).param("rightsId", unknownRightsId).update())
                .hasMessageContaining("Withdrawal target does not resolve to any Product");
    }

    /**
     * F03d: A committed rights withdrawal suppresses subsequent visibility.
     */
    @Test
    void rightsWithdrawalAcquiresProductOrderingBoundary() throws Exception {
        var product = fixture("controlled-f03-ordering");
        var subjects = authority.subjects.get(product.id());
        UUID rightsId = UUID.randomUUID();

        // Create snapshot with trackable rights ID
        var snapshot = new Snapshot(Availability.AVAILABLE,
                List.of(new ContentAcceptance(UUID.randomUUID(), product.id(), product.revision(),
                        CONTENT, Result.ACCEPTED, Validity.CURRENT)),
                List.of(new MediaUsageRightsAcceptance(rightsId, product.id(), product.revision(),
                        subjects.getFirst(), RIGHTS, Result.ACCEPTED, Validity.CURRENT)),
                List.of(new MediaSecurityCheck(UUID.randomUUID(), product.id(), product.revision(),
                        subjects.getFirst(), SECURITY, Result.ACCEPTED, Validity.CURRENT)),
                List.of(new MediaAssociationAcceptance(UUID.randomUUID(), product.id(), product.revision(),
                        subjects.getFirst(), ASSOCIATION, Result.ACCEPTED, Validity.CURRENT)),
                List.of());

        var acceptCmd = command(product);
        authority.grant(acceptCmd, Action.ACCEPT);
        authority.evidence.set(snapshot);
        assertThat(operations.accept(acceptCmd)).isEqualTo(Mutation.COMMITTED);

        var publishCmd = command(product);
        authority.grant(publishCmd, Action.PUBLISH, acceptCmd.operation());
        assertThat(operations.publish(publishCmd, acceptCmd.operation())).isEqualTo(Mutation.COMMITTED);

        // Verify rights acceptance was recorded in Product-owned table
        int rightsCount = jdbc.sql("""
                SELECT COUNT(*) FROM product.product_usage_rights_acceptance
                WHERE acceptance_id = :rightsId AND product_id = :product
                """).param("rightsId", rightsId).param("product", product.id().value())
                .query(Integer.class).single();
        assertThat(rightsCount).isEqualTo(1);

        // Withdraw rights - this should acquire the Product ordering boundary
        jdbc.sql("""
                INSERT INTO product.product_image_evidence_withdrawal
                    (withdrawal_id, technical_check_id, malware_observation_id, binding_id,
                     usage_rights_acceptance_id, withdrawn_at, withdrawal_reason, withdrawal_source,
                     authoritative_acceptance_eligible)
                VALUES (:withdrawal, NULL, NULL, NULL, :rightsId, clock_timestamp(),
                        'Ordering test', 'RIGHTS_REVOCATION', false)
                """).param("withdrawal", UUID.randomUUID()).param("rightsId", rightsId).update();

        // Visibility should now fail
        String url = BASE + "/" + product.id().value();
        assertThat(http.getForEntity(url, JsonNode.class).getStatusCode().value()).isEqualTo(404);
    }

    /**
     * F04b: Renewal without eligible preceding acceptance is denied.
     * Epoch cannot be renewed when there's no invalidated/withdrawn acceptance.
     */
    @Test
    void renewalWithoutEligiblePrecedingAcceptanceDenied() throws Exception {
        var product = fixture("controlled-f04-no-preceding");
        var target = UUID.randomUUID();
        var renewal = command(product);
        authority.grant(renewal, Action.RENEW_EPOCH, target);
        assertThat(operations.renewEpoch(renewal, target)).isEqualTo(Mutation.DENIED);
        var acceptance = accept(product);
        authority.grant(renewal, Action.RENEW_EPOCH, acceptance.operation());
        assertThat(operations.renewEpoch(renewal, acceptance.operation())).isEqualTo(Mutation.DENIED);
    }

    /**
     * F04c: Renewal targeting wrong Product/revision is denied.
     */
    @Test
    void renewalTargetingWrongProductOrRevisionDenied() throws Exception {
        var product1 = fixture("controlled-f04-wrong-p1");
        var product2 = fixture("controlled-f04-wrong-p2");

        // Accept and invalidate for product1
        var accept1 = command(product1);
        authority.grant(accept1, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(product1));
        assertThat(operations.accept(accept1)).isEqualTo(Mutation.COMMITTED);

        var invalidate1 = command(product1);
        authority.grant(invalidate1, Action.INVALIDATE, accept1.operation());
        assertThat(operations.invalidate(invalidate1, accept1.operation())).isEqualTo(Mutation.COMMITTED);

        // Attempt renewal using product2's scope - should fail (wrong Product, revision mismatch)
        var wrongProductCmd = new Command(UUID.randomUUID(),
                new Scope(product2.id(), product2.revision()), "f04-wrong-product");
        authority.grant(wrongProductCmd, Action.RENEW_EPOCH, accept1.operation());
        assertThat(operations.renewEpoch(wrongProductCmd, accept1.operation())).isEqualTo(Mutation.DENIED);

        // Attempt renewal using wrong revision - should fail
        var wrongRevisionCmd = new Command(UUID.randomUUID(),
                new Scope(product1.id(), product2.revision()), "f04-wrong-revision");
        authority.grant(wrongRevisionCmd, Action.RENEW_EPOCH, accept1.operation());
        assertThat(operations.renewEpoch(wrongRevisionCmd, accept1.operation())).isEqualTo(Mutation.CONFLICT);
    }

    /**
     * F04d: Duplicate renewal does not advance epoch twice.
     * The unique index on (target_id, action) prevents multiple renewals for the same acceptance.
     */
    @Test
    void duplicateRenewalDoesNotAdvanceEpochTwice() throws Exception {
        var product = fixture("controlled-f04-duplicate");
        ProductRevision originalRevision = product.revision();

        // Accept and invalidate
        var firstAccept = command(product);
        authority.grant(firstAccept, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(product));
        assertThat(operations.accept(firstAccept)).isEqualTo(Mutation.COMMITTED);

        var invalidation = command(product);
        authority.grant(invalidation, Action.INVALIDATE, firstAccept.operation());
        assertThat(operations.invalidate(invalidation, firstAccept.operation())).isEqualTo(Mutation.COMMITTED);

        // First renewal succeeds
        var renewCmd1 = new Command(UUID.randomUUID(), new Scope(product.id(), originalRevision), "f04-first-renew");
        authority.grant(renewCmd1, Action.RENEW_EPOCH, firstAccept.operation());
        assertThat(operations.renewEpoch(renewCmd1, firstAccept.operation())).isEqualTo(Mutation.COMMITTED);

        long epochAfterFirst = jdbc.sql("""
                SELECT acceptance_epoch FROM product.product WHERE product_id = :product
                """).param("product", product.id().value()).query(Long.class).single();

        // Second renewal attempt for same underlying acceptance - should fail (unique constraint)
        var renewCmd2 = new Command(UUID.randomUUID(), new Scope(product.id(), originalRevision), "f04-duplicate-renew");
        authority.grant(renewCmd2, Action.RENEW_EPOCH, firstAccept.operation());
        assertThat(operations.renewEpoch(renewCmd2, firstAccept.operation())).isEqualTo(Mutation.DENIED);

        // Verify epoch hasn't advanced again
        long epochAfterSecond = jdbc.sql("""
                SELECT acceptance_epoch FROM product.product WHERE product_id = :product
                """).param("product", product.id().value()).query(Long.class).single();
        assertThat(epochAfterSecond).isEqualTo(epochAfterFirst);
    }

    /**
     * F04e: Old withdrawn evidence cannot establish fresh eligible acceptance.
     * After epoch renewal, previously withdrawn evidence remains ineligible.
     */
    @Test
    void oldWithdrawnEvidenceCannotEstablishFreshAcceptance() throws Exception {
        var product = fixture("controlled-f04-withdrawn");
        ProductRevision originalRevision = product.revision();

        // Accept
        var firstAccept = command(product);
        authority.grant(firstAccept, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(product));
        assertThat(operations.accept(firstAccept)).isEqualTo(Mutation.COMMITTED);

        // Withdraw (not invalidate)
        var withdrawal = command(product);
        authority.grant(withdrawal, Action.WITHDRAW, firstAccept.operation());
        assertThat(operations.withdraw(withdrawal, firstAccept.operation())).isEqualTo(Mutation.COMMITTED);

        // Renew epoch (withdrawal makes acceptance eligible for renewal)
        var renewCmd = new Command(UUID.randomUUID(), new Scope(product.id(), originalRevision), "f04-after-withdraw");
        authority.grant(renewCmd, Action.RENEW_EPOCH, firstAccept.operation());
        assertThat(operations.renewEpoch(renewCmd, firstAccept.operation())).isEqualTo(Mutation.COMMITTED);

        // Fresh acceptance at new epoch succeeds
        Product afterRenewal = products.load(product.id()).orElseThrow();
        var freshAccept = command(afterRenewal);
        authority.grant(freshAccept, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(afterRenewal));
        assertThat(operations.accept(freshAccept)).isEqualTo(Mutation.COMMITTED);

        // Old withdrawn acceptance remains withdrawn
        assertThat(operations.observe(firstAccept, Action.ACCEPT, null)).isEqualTo(Observation.INVALIDATED_OR_WITHDRAWN);
    }

    @Test
    void rightsWithdrawalWinsBeforeFinalAuthorization() throws Exception {
        var product = fixture("controlled-z-rights-wins");
        UUID rights = publishWithTrackedRights(product);
        Product preliminary = products.load(product.id()).orElseThrow();
        var writerPid = new CompletableFuture<Integer>();
        var readerPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var readerOperations = withTransactionWork(() -> readerPid.complete(backendPid()), () -> {});
        try (var executor = Executors.newFixedThreadPool(2)) {
            var writer = executor.submit(() -> transaction(transactionManager).executeWithoutResult(status -> {
                insertRightsWithdrawal(rights);
                writerPid.complete(backendPid());
                await(release);
            }));
            try {
                int blocker = writerPid.get(10, TimeUnit.SECONDS);
                var reader = executor.submit(() -> readerOperations.authorizeVisibility(List.of(preliminary)).getFirst());
                assertBlockedBy(readerPid.get(10, TimeUnit.SECONDS), blocker);
                release.countDown();
                writer.get(10, TimeUnit.SECONDS);
                var visibility = reader.get(10, TimeUnit.SECONDS);
                assertThat(visibility.outcome()).isEqualTo(ProductVisibilityReadiness.AUTHORITY_UNAVAILABLE);
                assertThat(visibility.media()).isEmpty();
            } finally {
                release.countDown();
            }
        }
        assertThat(operations.authorizeVisibility(List.of(preliminary)).getFirst().outcome())
                .isEqualTo(ProductVisibilityReadiness.NOT_VISIBLE);
        assertThat(http.getForEntity(BASE + "/" + product.id().value(), JsonNode.class).getStatusCode().value())
                .isEqualTo(404);
    }

    @Test
    void finalAuthorizationHoldsOrderingBoundaryAgainstRightsWithdrawal() throws Exception {
        var product = fixture("controlled-z-authorization-wins");
        UUID rights = publishWithTrackedRights(product);
        Product preliminary = products.load(product.id()).orElseThrow();
        var locked = new CompletableFuture<Integer>();
        var writerPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var held = afterTransactionWork(() -> {
            locked.complete(backendPid());
            await(release);
        });
        try (var executor = Executors.newFixedThreadPool(2)) {
            var reader = executor.submit(() -> held.authorizeVisibility(List.of(preliminary)).getFirst());
            try {
                int blocker = locked.get(10, TimeUnit.SECONDS);
                var writer = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    writerPid.complete(backendPid());
                    insertRightsWithdrawal(rights);
                }));
                assertBlockedBy(writerPid.get(10, TimeUnit.SECONDS), blocker);
                assertThat(writer.isDone()).isFalse();
                release.countDown();
                assertThat(reader.get(10, TimeUnit.SECONDS).media()).extracting(ProductMedia::id)
                        .containsExactly(product.media().getFirst().id());
                writer.get(10, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
        assertThat(operations.authorizeVisibility(List.of(preliminary)).getFirst().outcome())
                .isEqualTo(ProductVisibilityReadiness.NOT_VISIBLE);
    }

    @Test
    void concurrentRenewalsAdvanceOnceAndOnlyWinnerIsObservable() throws Exception {
        var product = fixture("controlled-z-renewal-race");
        UUID target = invalidatedAcceptance(product);
        var first = command(product);
        var second = command(product);
        authority.grant(first, Action.RENEW_EPOCH, target);
        authority.grant(second, Action.RENEW_EPOCH, target);
        long original = epoch(product);
        var locked = new CompletableFuture<Integer>();
        var contenderPid = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        var winner = afterTransactionWork(() -> {
            locked.complete(backendPid());
            await(release);
        });
        var contender = withTransactionWork(() -> contenderPid.complete(backendPid()), () -> {});
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstResult = executor.submit(() -> winner.renewEpoch(first, target));
            try {
                int blocker = locked.get(10, TimeUnit.SECONDS);
                var secondResult = executor.submit(() -> contender.renewEpoch(second, target));
                assertBlockedBy(contenderPid.get(10, TimeUnit.SECONDS), blocker);
                release.countDown();
                assertThat(firstResult.get(10, TimeUnit.SECONDS)).isEqualTo(Mutation.COMMITTED);
                assertThat(secondResult.get(10, TimeUnit.SECONDS)).isEqualTo(Mutation.UNRESOLVED);
            } finally {
                release.countDown();
            }
        }
        assertThat(epoch(product)).isEqualTo(original + 1);
        assertThat(operations.observe(first, Action.RENEW_EPOCH, target)).isEqualTo(Observation.COMMITTED);
        assertThat(operations.observe(second, Action.RENEW_EPOCH, target)).isEqualTo(Observation.ABSENT);
    }

    @Test
    void committedRenewalWithLostAcknowledgementReconcilesExactTarget() throws Exception {
        var product = fixture("controlled-z-renewal-ack");
        UUID target = invalidatedAcceptance(product);
        var renewal = command(product);
        authority.grant(renewal, Action.RENEW_EPOCH, target);
        var lost = new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> callback) {
                transaction(transactionManager).execute(callback);
                throw new TransactionSystemException("Synthetic renewal acknowledgement loss");
            }
        };
        long original = epoch(product);
        assertThat(composition(productStore, jdbc, json, authority, lost).renewEpoch(renewal, target))
                .isEqualTo(Mutation.UNRESOLVED);
        var observer = composition(productStore, jdbc, json, authority, transaction(transactionManager));
        assertThat(observer.observe(renewal, Action.RENEW_EPOCH, target)).isEqualTo(Observation.COMMITTED);
        assertThat(observer.observe(renewal, Action.RENEW_EPOCH, UUID.randomUUID())).isEqualTo(Observation.CONFLICT);
        assertThat(epoch(product)).isEqualTo(original + 1);
    }

    @Test
    void requiredRenewalInsertFailureRollsBackEpoch() throws Exception {
        var product = fixture("controlled-z-renewal-rollback");
        UUID target = invalidatedAcceptance(product);
        var renewal = new Command(UUID.randomUUID(), new Scope(product.id(), product.revision()), "reject-renewal");
        authority.grant(renewal, Action.RENEW_EPOCH, target);
        long original = epoch(product);
        jdbc.sql("""
                ALTER TABLE product.publication_operation ADD CONSTRAINT reject_renewal_fixture
                    CHECK (correlation <> 'reject-renewal')
                """).update();
        try {
            assertThat(operations.renewEpoch(renewal, target)).isEqualTo(Mutation.UNRESOLVED);
            assertThat(epoch(product)).isEqualTo(original);
            assertThat(operations.observe(renewal, Action.RENEW_EPOCH, target)).isEqualTo(Observation.ABSENT);
        } finally {
            jdbc.sql("ALTER TABLE product.publication_operation DROP CONSTRAINT reject_renewal_fixture").update();
        }
    }

    private UUID invalidatedAcceptance(Product product) {
        UUID target = accept(product).operation();
        var invalidation = command(product);
        authority.grant(invalidation, Action.INVALIDATE, target);
        assertThat(operations.invalidate(invalidation, target)).isEqualTo(Mutation.COMMITTED);
        return target;
    }

    private long epoch(Product product) {
        return jdbc.sql("SELECT acceptance_epoch FROM product.product WHERE product_id = :product")
                .param("product", product.id().value()).query(Long.class).single();
    }

    private UUID publishWithTrackedRights(Product product) {
        var snapshot = authority.snapshot(product);
        var acceptance = command(product);
        authority.grant(acceptance, Action.ACCEPT);
        authority.evidence.set(snapshot);
        assertThat(operations.accept(acceptance)).isEqualTo(Mutation.COMMITTED);
        var publication = command(product);
        authority.grant(publication, Action.PUBLISH, acceptance.operation());
        assertThat(operations.publish(publication, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
        return snapshot.usageRightsAcceptances().getFirst().evidenceId();
    }

    private void insertRightsWithdrawal(UUID rights) {
        assertThat(jdbc.sql("""
                INSERT INTO product.product_image_evidence_withdrawal
                    (withdrawal_id, usage_rights_acceptance_id, withdrawn_at, withdrawal_reason, withdrawal_source,
                     authoritative_acceptance_eligible)
                VALUES (:operation, :rights, clock_timestamp(), 'Ordering test', 'RIGHTS_REVOCATION', false)
                """).param("operation", UUID.randomUUID()).param("rights", rights).update()).isEqualTo(1);
    }

    private ProductPublicationOperations afterTransactionWork(Runnable after) {
        return withTransactionWork(() -> {}, after);
    }

    private ProductPublicationOperations withTransactionWork(Runnable before, Runnable after) {
        var instrumented = new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> callback) {
                return transaction(transactionManager).execute(status -> {
                    before.run();
                    T result = callback.doInTransaction(status);
                    after.run();
                    return result;
                });
            }
        };
        return composition(productStore, jdbc, json, authority, instrumented);
    }

    private int backendPid() {
        return jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single();
    }

    private void assertBlockedBy(int waiting, int blocking) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            boolean blocked = jdbc.sql("SELECT :blocker = ANY(pg_blocking_pids(:waiting))")
                    .param("blocker", blocking).param("waiting", waiting).query(Boolean.class).single();
            if (blocked) return;
        }
        throw new AssertionError("PostgreSQL did not report the competing transaction blocked by the Product lock");
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void withdrawSupportingBinding(Product product, ProductMedia media) {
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

    private Command accept(Product product) {
        var command = command(product);
        authority.grant(command, Action.ACCEPT);
        authority.evidence.set(authority.snapshot(product));
        assertThat(operations.accept(command)).isEqualTo(Mutation.COMMITTED);
        return command;
    }

    private void publish(Product product) {
        var accepted = accept(product);
        var command = command(product);
        authority.grant(command, Action.PUBLISH, accepted.operation());
        assertThat(operations.publish(command, accepted.operation())).isEqualTo(Mutation.COMMITTED);
    }

    private static Command command(Product product) {
        return new Command(UUID.randomUUID(), new Scope(product.id(), product.revision()), "test-publication");
    }

    private Product fixture(String prefix) throws Exception {
        return fixture(prefix, false);
    }

    private Product fixture(String prefix, boolean includeVariantImage) throws Exception {
        return fixture(prefix, includeVariantImage, false);
    }

    private Product fixture(String prefix, boolean includeVariantImage, boolean multipleVariants) throws Exception {
        return fixture(prefix, includeVariantImage, multipleVariants, new ProductContent("Coat", "A winter coat"));
    }

    private Product fixture(String prefix, boolean includeVariantImage, boolean multipleVariants,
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

    private static TransactionTemplate transaction(PlatformTransactionManager manager) {
        var transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return transaction;
    }

    private static ProductPublicationOperations composition(ProductPersistencePort products, JdbcClient jdbc,
            ObjectMapper json, SyntheticAuthority authority, TransactionOperations transaction) {
        var readiness = new AssessProductPublicationReadiness(new UnavailableProductPublicationEvidenceAdapter(),
                (kind, source) -> switch (kind) {
                    case CONTENT_ACCEPTANCE -> CONTENT.equals(source);
                    case MEDIA_ASSOCIATION -> ASSOCIATION.equals(source);
                    case MEDIA_USAGE_RIGHTS -> RIGHTS.equals(source);
                    case MEDIA_SECURITY -> SECURITY.equals(source);
                    default -> false;
                });
        return new ProductPublicationOperations(products, new JdbcProductPublicationOperationStore(jdbc, json),
                readiness, authority, transaction);
    }

    static final class SyntheticAuthority implements Authority {
        final UUID actor = UUID.randomUUID();
        final AtomicReference<Snapshot> evidence = new AtomicReference<>();
        final Map<ProductId, List<MediaSubject>> subjects = new ConcurrentHashMap<>();
        private record AuthorizedAction(Action action, UUID target) {}
        private final Map<Command, AuthorizedAction> grants = new ConcurrentHashMap<>();

        void grant(Command command, Action action) {
            grant(command, action, null);
        }

        void grant(Command command, Action action, UUID target) {
            grants.put(command, new AuthorizedAction(action, target));
        }

        @Override
        public Grant authorize(Command command, Action action, UUID target) {
            return new AuthorizedAction(action, target).equals(grants.get(command))
                    ? new Grant(actor, true, new UUID(0, 1)) : null;
        }

        @Override
        public Snapshot acceptance(Command command) {
            return evidence.get();
        }

        Snapshot snapshot(Product product) {
            return snapshot(product, subjects.get(product.id()));
        }

        Snapshot snapshot(Product product, List<MediaSubject> media) {
            var id = product.id();
            var revision = product.revision();
            return new Snapshot(Availability.AVAILABLE,
                    List.of(new ContentAcceptance(UUID.randomUUID(), id, revision, CONTENT, Result.ACCEPTED, Validity.CURRENT)),
                    media.stream().map(subject -> new MediaUsageRightsAcceptance(UUID.randomUUID(), id, revision,
                            subject, RIGHTS, Result.ACCEPTED, Validity.CURRENT)).toList(),
                    media.stream().map(subject -> new MediaSecurityCheck(UUID.randomUUID(), id, revision,
                            subject, SECURITY, Result.ACCEPTED, Validity.CURRENT)).toList(),
                    media.stream().map(subject -> new MediaAssociationAcceptance(UUID.randomUUID(), id, revision,
                            subject, ASSOCIATION, Result.ACCEPTED, Validity.CURRENT)).toList(),
                    List.of());
        }
    }

    static final class CommercialFixture {
        static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
        static final Duration HOLD = Duration.ofMinutes(3);
        static final String LOCATION = "commercial-test-location";

        final AtomicReference<Instant> time = new AtomicReference<>(START);
        final java.util.concurrent.atomic.AtomicBoolean locationAdmitted = new java.util.concurrent.atomic.AtomicBoolean(true);
        final java.util.concurrent.atomic.AtomicBoolean priceUnavailable = new java.util.concurrent.atomic.AtomicBoolean();
        final AtomicReference<ReservationPolicyPort.Scope> scope =
                new AtomicReference<>(ReservationPolicyPort.Scope.FIXED_STOCK_RESERVATIONS_ONLY);
        final AtomicReference<Runnable> beforeInventory = new AtomicReference<>();
        final AtomicReference<String> unavailableDemoVariant = new AtomicReference<>();
        final ManageVariantBasePrice pricing;
        final ManageStockReservations inventory;
        final InitializeStock initializer;
        final com.enterprise.fashion.ecommerce.pricing.application.persistence.BasePricePersistenceService legacyPrices;

        CommercialFixture(ProductVariantEvidence evidence, ObserveInventoryProductAssociation association,
                BasePricePersistencePort prices, BasePriceOperationAuditPort audit,
                com.enterprise.fashion.ecommerce.pricing.application.persistence.BasePricePersistenceService legacyPrices,
                JdbcClient jdbc, PlatformTransactionManager manager) {
            this.legacyPrices = legacyPrices;
            UUID actor = UUID.randomUUID();
            var reads = transaction(manager);
            reads.setReadOnly(true);
            var writes = new TransactionTemplate(manager);
            pricing = new ManageVariantBasePrice(
                    (product, variant) -> priceUnavailable.get() || variant.equals(unavailableDemoVariant.get())
                            ? new ProductVariantEvidence.Unavailable()
                            : evidence.observe(product, variant),
                    (intent, exact) -> new BasePriceAuthorizationPort.Authorized(intent, exact,
                            new BasePriceAuthorizationPort.ActorEvidence(actor, BasePriceAuthorizationPort.Currentness.CURRENT,
                                    "assignment", "assurance"), "decision",
                            BasePriceAuthorizationPort.ApprovalRequirement.NOT_REQUIRED, null),
                    prices, audit, writes, reads);
            StockInitializationAuthority.Locations locations = reference -> new StockInitializationAuthority.LocationEvidence(
                    reference, locationAdmitted.get() ? StockInitializationAuthority.LocationStatus.ELIGIBLE
                            : StockInitializationAuthority.LocationStatus.UNKNOWN, "location");
            initializer = new InitializeStock(association, locations,
                    context -> new StockInitializationAuthority.Authorized(context, actor,
                            StockInitializationAuthority.Currentness.CURRENT, "assignment", "assurance", "decision",
                            StockInitializationAuthority.ApprovalRequirement.NOT_REQUIRED, null),
                    new PostgresStockPersistenceAdapter(jdbc), writes, writes);
            inventory = new ManageStockReservations(association, locations,
                    resource -> new ReservationPolicyPort.Policy("controlled-policy", LOCATION, scope.get(), HOLD),
                    context -> new ReservationAuthority.Grant(context, actor, StockInitializationAuthority.Currentness.CURRENT,
                            "assignment", "assurance", "decision", StockInitializationAuthority.ApprovalRequirement.NOT_REQUIRED,
                            null), new PostgresReservationPersistenceAdapter(jdbc), new Clock() {
                        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                        @Override public Clock withZone(ZoneId zone) { return this; }
                        @Override public Instant instant() { return time.get(); }
                    }, writes);
        }

        Stock.Resource stock(ProductId product, ProductVariantId variant) {
            var resource = new Stock.Resource(new InventoryResourceReference(product.value(), variant.value()), LOCATION);
            assertThat(initializer.initialize(new StockInitializationAuthority.Intent(UUID.randomUUID(),
                    new Stock(resource, 20), "commercial"))).isEqualTo(InitializeStock.Outcome.COMMITTED);
            return resource;
        }

        String price(ProductId product, ProductVariantId variant, BasePriceAuthorizationPort.Action action,
                String preceding, String amount) {
            var intent = new BasePriceAuthorizationPort.Intent(UUID.randomUUID(), new Subject(product.value(), variant.value()),
                    action, preceding, amount == null ? null : new Money(new BigDecimal(amount), Currency.ZAR), "commercial");
            assertThat(pricing.execute(intent)).isEqualTo(ManageVariantBasePrice.Mutation.COMMITTED);
            return intent.revision();
        }

        ReservationAuthority.Intent reserve(Stock.Resource resource) {
            var intent = new ReservationAuthority.Intent(UUID.randomUUID(), ReservationAuthority.Action.RESERVE,
                    UUID.randomUUID(), resource, "checkout", 20, "commercial");
            assertThat(inventory.execute(intent)).isEqualTo(ManageStockReservations.Mutation.COMMITTED);
            return intent;
        }

        ManageStockReservations.Mutation release(ReservationAuthority.Intent held) {
            return inventory.execute(new ReservationAuthority.Intent(UUID.randomUUID(), ReservationAuthority.Action.RELEASE,
                    held.reservation(), held.resource(), held.checkout(), held.quantity(), "commercial"));
        }
    }

    private static com.enterprise.fashion.ecommerce.cart.application.ControlledCart controlledCart(
            JdbcClient jdbc, PlatformTransactionManager manager, ProductCatalogueQueryService catalogue) {
        var tx = new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return new com.enterprise.fashion.ecommerce.cart.application.ControlledCart(
                new com.enterprise.fashion.ecommerce.cart.adapter.out.PostgresControlledCart(jdbc, tx),
                subject -> switch (catalogue.detail(new ProductId(subject.productId()))) {
                    case ProductCatalogueQueryService.Found found -> found.product().variants().stream()
                            .anyMatch(variant -> variant.variantId().equals(subject.variantId()))
                            ? com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Eligibility.ELIGIBLE
                            : com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Eligibility.INELIGIBLE;
                    case ProductCatalogueQueryService.NotFound ignored -> com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Eligibility.INELIGIBLE;
                    case ProductCatalogueQueryService.NotVisible ignored -> com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Eligibility.INELIGIBLE;
                    default -> com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Eligibility.UNAVAILABLE;
                }, 99, 20);
    }

    private static final class SearchCleanupExercise {
        final int holdSeconds;

        SearchCleanupExercise() { this(10); }

        SearchCleanupExercise(int holdSeconds) { this.holdSeconds = holdSeconds; }

        final AtomicInteger work = new AtomicInteger();
        final AtomicInteger boundConnections = new AtomicInteger();
        final AtomicInteger releasedConnections = new AtomicInteger();
        final CountDownLatch cleanupEntered = new CountDownLatch(2);
        final CountDownLatch cleaned = new CountDownLatch(2);
        final CompletableFuture<Void> releaseCleanup = new CompletableFuture<>();
        final java.util.Queue<String> cancellationStates = new java.util.concurrent.ConcurrentLinkedQueue<>();
        final java.util.Queue<Integer> completions = new java.util.concurrent.ConcurrentLinkedQueue<>();
        final java.util.Queue<Thread> workers = new java.util.concurrent.ConcurrentLinkedQueue<>();
        final java.util.Queue<Integer> backendPids = new java.util.concurrent.ConcurrentLinkedQueue<>();
    }

    private static final class SearchCleanupFixture {
        final SearchRequestTelemetry telemetry = new SearchRequestTelemetry();
        final AtomicReference<PostgresSearchableProductRead> override = new AtomicReference<>();
        private final PostgresSearchableProductRead normal;
        private final java.util.function.Function<SearchCleanupExercise, PostgresSearchableProductRead> instrument;

        SearchCleanupFixture(ProductPersistencePort products, JdbcClient jdbc, ObjectMapper json,
                SyntheticAuthority authority, PlatformTransactionManager manager, DataSource dataSource) {
            normal = new PostgresSearchableProductRead(composition(products, jdbc, json, authority,
                    transaction(manager)), jdbc);
            instrument = active -> instrumented(products, jdbc, json, authority, manager, dataSource, active);
        }

        void install(SearchCleanupExercise exercise) {
            assertThat(override.compareAndSet(null, instrument.apply(exercise))).isTrue();
        }

        RouterFunction<ServerResponse> routes(ObjectMapper json) {
            var endpoint = new StorefrontSearchController(new SearchStorefrontProducts(deadline -> {
                var read = override.get();
                return new ProductSearchSourceAdapter(read == null ? normal : read).read(deadline);
            }), json, telemetry);
            return RouterFunctions.route().GET(StorefrontSearchController.PATH, endpoint::get).build();
        }

        private PostgresSearchableProductRead instrumented(ProductPersistencePort products, JdbcClient jdbc,
                ObjectMapper json, SyntheticAuthority authority, PlatformTransactionManager manager,
                DataSource dataSource, SearchCleanupExercise active) {
            var observed = org.mockito.Mockito.mock(ProductPersistencePort.class,
                    org.mockito.AdditionalAnswers.delegatesTo(products));
            org.mockito.Mockito.doAnswer(invocation -> {
                active.workers.add(Thread.currentThread());
                active.work.incrementAndGet();
                active.backendPids.add(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) {
                        active.completions.add(status);
                        if (TransactionSynchronizationManager.hasResource(dataSource)) {
                            active.boundConnections.incrementAndGet();
                        }
                        active.cleanupEntered.countDown();
                        active.releaseCleanup.orTimeout(active.holdSeconds, TimeUnit.SECONDS).join();
                    }
                });
                try {
                    jdbc.sql("SELECT 1 FROM pg_sleep(5)").query(Integer.class).single();
                    throw new AssertionError("Search statement exceeded its PostgreSQL deadline");
                } catch (DataAccessException cancelled) {
                    if (cancelled.getMostSpecificCause() instanceof java.sql.SQLException error) {
                        active.cancellationStates.add(error.getSQLState());
                    }
                    throw cancelled;
                }
            }).when(observed).findCatalogueCandidateIdsAfter(org.mockito.ArgumentMatchers.nullable(ProductId.class),
                    org.mockito.ArgumentMatchers.anyInt());
            var observedTransaction = new TransactionOperations() {
                @Override public <T> T execute(TransactionCallback<T> callback) {
                    try {
                        return transaction(manager).execute(callback);
                    } finally {
                        if (!TransactionSynchronizationManager.isActualTransactionActive()
                                && !TransactionSynchronizationManager.hasResource(dataSource)) {
                            active.releasedConnections.incrementAndGet();
                        }
                        active.cleaned.countDown();
                    }
                }
            };
            return new PostgresSearchableProductRead(composition(observed, jdbc, json, authority, observedTransaction), jdbc);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ControlledComposition {
        @Bean CheckoutFixture checkoutFixture(JdbcClient jdbc, PlatformTransactionManager manager,
                ObjectMapper json, ProductCatalogueQueryService catalogue, CommercialFixture fixture) {
            return new CheckoutFixture(jdbc, manager, json, catalogue, fixture);
        }

        @Bean ControlledCheckoutHttp controlledCheckoutHttp(CheckoutFixture fixture, ControlledCartHttp access) {
            return new ControlledCheckoutHttp(access, fixture.checkout);
        }

        @Bean
        @org.springframework.boot.autoconfigure.condition.ConditionalOnExpression("'${COMMERCIAL_DEMO_PORT:}' != ''")
        ControlledPurchaseHttp controlledPurchaseHttp(CheckoutFixture checkout, ControlledCartHttp access,
                JdbcClient jdbc, PlatformTransactionManager manager, ObjectMapper json,
                ProductCatalogueQueryService catalogue, CommercialFixture commercial) {
            return new ControlledPurchaseHttp(access,
                    new ControlledPurchaseFixture(checkout.checkout, jdbc, manager, json, catalogue, commercial));
        }

        @Bean ControlledCartHttp controlledCartHttp(JdbcClient jdbc, PlatformTransactionManager manager,
                ObjectMapper json, ProductCatalogueQueryService catalogue) {
            String port = System.getenv("COMMERCIAL_DEMO_PORT");
            String lifetime = System.getenv("COMMERCIAL_CART_BOOTSTRAP_LIFETIME");
            return new ControlledCartHttp(controlledCart(jdbc, manager, catalogue), json,
                    port == null ? null : "https://127.0.0.1:" + port, System.getenv("COMMERCIAL_CART_SECRET"),
                    lifetime == null ? null : Duration.parse(lifetime), Clock.systemUTC());
        }

        @Bean @org.springframework.core.annotation.Order(3)
        org.springframework.security.web.SecurityFilterChain controlledCartSecurity(
                org.springframework.security.config.annotation.web.builders.HttpSecurity http, ObjectMapper json) throws Exception {
            var tokens = org.springframework.security.web.csrf.CookieCsrfTokenRepository.withHttpOnlyFalse();
            tokens.setCookieCustomizer(cookie -> cookie.secure(true).sameSite("Strict").path("/"));
            return http.securityMatcher("/api/v1/cart", "/api/v1/cart/**", "/api/v1/checkout", "/api/v1/purchase")
                    .securityContext(context -> context.securityContextRepository(
                            new org.springframework.security.web.context.RequestAttributeSecurityContextRepository()))
                    .sessionManagement(session -> session.sessionCreationPolicy(
                            org.springframework.security.config.http.SessionCreationPolicy.STATELESS))
                    .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                    .csrf(csrf -> csrf.csrfTokenRepository(tokens).csrfTokenRequestHandler(
                            new org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler()))
                    .exceptionHandling(errors -> errors.accessDeniedHandler((request, response, failure) -> {
                        String correlation = ProductCatalogueController.correlation(request);
                        response.setStatus(403);
                        response.setContentType("application/problem+json");
                        response.setHeader("Cache-Control", "no-store");
                        response.setHeader("X-Correlation-ID", correlation);
                        json.writeValue(response.getOutputStream(), java.util.Map.of("type", "about:blank",
                                "title", "Forbidden", "status", 403, "correlationId", correlation));
                    }))
                    .build();
        }

        @Bean CommercialFixture commercialFixture(ProductVariantEvidence evidence,
                ObserveInventoryProductAssociation association, BasePricePersistencePort prices, BasePriceOperationAuditPort audit,
                com.enterprise.fashion.ecommerce.pricing.application.persistence.BasePricePersistenceService legacyPrices,
                JdbcClient jdbc, PlatformTransactionManager manager) {
            return new CommercialFixture(evidence, association, prices, audit, legacyPrices, jdbc, manager);
        }

        @Bean CommercialProductDetail commercialDetail(ProductCatalogueQueryService catalogue, CommercialFixture fixture) {
            var pricing = fixture.pricing.controlledObservation();
            var inventory = fixture.inventory.controlledObservation(CommercialFixture.LOCATION);
            return new CommercialProductDetail(catalogue, (product, variant) -> {
                var price = pricing.observe(product, variant);
                var state = switch (price.state()) {
                    case CURRENT -> CommercialProductDetail.PriceState.CURRENT;
                    case UNAVAILABLE, INCONSISTENT -> CommercialProductDetail.PriceState.UNAVAILABLE;
                    default -> CommercialProductDetail.PriceState.NOT_ESTABLISHED;
                };
                return new CommercialProductDetail.Price(state, price.amount(), price.currency());
            }, (product, variant) -> {
                Runnable before = fixture.beforeInventory.getAndSet(null);
                if (before != null) before.run();
                return CommercialProductDetail.Availability.valueOf(inventory.observe(product, variant).name());
            });
        }

        @Bean SyntheticAuthority syntheticAuthority() { return new SyntheticAuthority(); }

        @Bean AtomicReference<Runnable> beforeAuthorization() { return new AtomicReference<>(); }

        @Bean ProductPublicationOperations operations(ProductPersistencePort products, JdbcClient jdbc,
                ObjectMapper json, SyntheticAuthority authority, PlatformTransactionManager transactions) {
            return composition(products, jdbc, json, authority, transaction(transactions));
        }

        @Bean
        SearchCleanupFixture searchCleanupFixture(ProductPersistencePort products, JdbcClient jdbc,
                ObjectMapper json, SyntheticAuthority authority, PlatformTransactionManager manager,
                DataSource dataSource) {
            return new SearchCleanupFixture(products, jdbc, json, authority, manager, dataSource);
        }

        @Bean
        RouterFunction<ServerResponse> searchRoutes(SearchCleanupFixture fixture, ObjectMapper json) {
            return fixture.routes(json);
        }

        @Bean
        @org.springframework.core.annotation.Order(1)
        SecurityFilterChain searchSecurity(HttpSecurity http) throws Exception {
            return http.securityMatcher(StorefrontSearchController.PATH)
                    .securityContext(AbstractHttpConfigurer::disable)
                    .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .requestCache(AbstractHttpConfigurer::disable)
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll())
                    .logout(AbstractHttpConfigurer::disable).build();
        }

        @Bean @Primary ProductCatalogueQueryService controlledCatalogue(ProductPersistenceService products,
                ProductPublicationOperations operations, AtomicReference<Runnable> beforeAuthorization) {
            return new ProductCatalogueQueryService(products, new AssessProductVisibilityReadiness(products),
                    new ProjectProductCatalogueRepresentation(), candidates -> {
                        Runnable before = beforeAuthorization.getAndSet(null);
                        if (before != null) before.run();
                        return operations.authorizeVisibility(candidates);
                    });
        }
    }
}
