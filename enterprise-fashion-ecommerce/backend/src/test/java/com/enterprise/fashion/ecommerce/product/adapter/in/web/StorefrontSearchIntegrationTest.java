package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import com.enterprise.fashion.ecommerce.EnterpriseFashionEcommerceApplication;
import com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Outcome;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery.Binding;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.ControlledComposition;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.SearchCleanupExercise;
import com.enterprise.fashion.ecommerce.product.adapter.out.persistence.PostgresSearchableProductRead;
import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.*;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPersistencePort;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Action;
import com.enterprise.fashion.ecommerce.product.application.usecase.*;
import com.enterprise.fashion.ecommerce.product.application.usecase.ProductPublicationOperations.*;
import com.enterprise.fashion.ecommerce.product.domain.model.*;
import com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry;
import com.enterprise.fashion.ecommerce.search.adapter.in.web.StorefrontSearchController;
import com.enterprise.fashion.ecommerce.search.adapter.out.product.ProductSearchSourceAdapter;
import com.enterprise.fashion.ecommerce.search.application.SearchStorefrontProducts;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.support.RouterFunctionMapping;
import org.springframework.web.util.ServletRequestPathUtils;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.composition;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.ERROR_500;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.INVALID_400;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.RESTART_409;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.SUCCESS_200;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.THROTTLED_429;
import static com.enterprise.fashion.ecommerce.search.adapter.in.web.SearchRequestTelemetry.Outcome.UNAVAILABLE_503;
import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(classes = {EnterpriseFashionEcommerceApplication.class, ControlledComposition.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"product.catalogue.cursor-secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "server.address=127.0.0.1", "server.tomcat.accesslog.enabled=false",
            "spring.mvc.log-request-details=false", "logging.level.org.springframework.web=WARN"})
class StorefrontSearchIntegrationTest extends ControlledPublicationFixture {
    // The commercial/publication suite owns a different container and Spring context.
    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18")
            .withCreateContainerCmdModifier(command -> command.getHostConfig()
                    .withPortBindings(new PortBinding(Ports.Binding.bindIp("127.0.0.1"), new ExposedPort(5432))));

    // Track cases with asynchronous publication or withdrawal separately from local finally blocks.
    private final Map<Product, UUID> publicationsToClean = new java.util.LinkedHashMap<>();

    @BeforeEach
    void verifyEmptySearchCandidatePopulation() {
        assertThat(searchableCandidateCount()).isZero();
        assertThat(cleanupFixture.override.get()).isNull();
    }

    @AfterEach
    void cleanSearchPublications() {
        unpublishSearchFixtures(publicationsToClean);
        assertThat(searchableCandidateCount()).isZero();
    }

    @Test
    void keywordSearchUsesCurrentGovernedPublicationAndDistinguishesInvalidAndEmpty(CapturedOutput output) throws Exception {
        Product product = fixture("search-http", false, false,
                new ProductContent("Synthetic search beacon", "A winter coat"));
        publishSearchFixture(publicationsToClean, product);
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
        publishSearchFixture(publicationsToClean, first);
        publishSearchFixture(publicationsToClean, second);
        var before = searchTotals();
        String path = StorefrontSearchController.PATH;
        var page = http.getForEntity(path + "?q=coat&pageSize=1", JsonNode.class);
        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getBody().path("items").size()).isEqualTo(1);
        String cursor = page.getBody().path("nextCursor").asText();
        assertThat(cursor).matches("[A-Za-z0-9_-]+");
        var decoder = java.util.Base64.getUrlDecoder();
        var encoder = java.util.Base64.getUrlEncoder().withoutPadding();
        byte[] cursorBytes = decoder.decode(cursor);
        assertThat(cursorBytes[0]).isEqualTo((byte) 1);
        String continuation = path + "?q=coat&pageSize=1&cursor=";
        String padded = cursor + "=";
        assertCursorProblem(continuation + "{cursor}", 400, padded, cursor);
        String shortFrame = encoder.encodeToString(new byte[]{1});
        assertCursorProblem(continuation + "{cursor}", 400, shortFrame);
        cursorBytes[0] = 3;
        String unsupportedVersion = encoder.encodeToString(cursorBytes);
        assertCursorProblem(continuation + "{cursor}", 400, unsupportedVersion);

        byte[] absentAnchor = "absent-cursor-product".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        String forged = encoder.encodeToString(java.nio.ByteBuffer.allocate(1 + absentAnchor.length + 32)
                .put((byte) 1).put(absentAnchor).put(cursorBytes, cursorBytes.length - 32, 32).array());
        assertCursorProblem(continuation + "{cursor}", 409, forged);
        assertCursorProblem(path + "?q=cursor-keyword-substitution&pageSize=1&cursor={cursor}",
                409, cursor, "cursor-keyword-substitution");
        assertCursorProblem(path + "?q=coat&pageSize=2&cursor={cursor}", 409, cursor);

        // Explicit default ordering is compatible with a v1 cursor issued when sort was omitted.
        var next = http.getForEntity(continuation + "{cursor}&sort=product-id-asc", JsonNode.class, cursor);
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
        assertSearchTotals(before, Map.of(SUCCESS_200, 2L, RESTART_409, 4L, INVALID_400, 4L));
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
                assertThat(exercise.cleanupEntered.await(10, TimeUnit.SECONDS))
                        .as("both cleanup callbacks (remaining=%s, entered traversal=%s, cancellation states=%s)",
                                exercise.cleanupEntered.getCount(), exercise.work.get(), exercise.cancellationStates)
                        .isTrue();
                assertThat(exercise.backendPids).hasSize(2).doesNotHaveDuplicates();
                assertThat(exercise.cancellationStates).containsExactlyInAnyOrder("57014", "57014");
                assertThat(exercise.completions).containsExactlyInAnyOrder(
                        TransactionSynchronization.STATUS_ROLLED_BACK, TransactionSynchronization.STATUS_ROLLED_BACK);
                for (var result : List.of(first, second)) {
                    var timeout = result.get(5, TimeUnit.SECONDS);
                    assertThat(timeout.getStatusCode().value()).isEqualTo(503);
                    assertUnavailableWithoutItems(timeout);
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
        publishSearchFixture(publicationsToClean, before);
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
                publishSearchFixture(publicationsToClean, after);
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
        publishSearchFixture(publicationsToClean, product);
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

            String filtered = StorefrontSearchController.PATH + "?q=" + term + "&colour=BLACK&pageSize=50";
            var filteredFirst = http.getForEntity(filtered, JsonNode.class);
            assertThat(searchIds(filteredFirst)).containsExactlyElementsOf(expected.subList(0, 50));
            String filteredCursor = filteredFirst.getBody().path("nextCursor").asText();
            assertThat(java.util.Base64.getUrlDecoder().decode(filteredCursor)[0]).isEqualTo((byte) 2);
            var filteredSecond = http.getForEntity(filtered + "&cursor=" + filteredCursor, JsonNode.class);
            assertThat(searchIds(filteredSecond)).containsExactlyElementsOf(expected.subList(50, 52));
            assertThat(filteredSecond.getBody().path("nextCursor").isNull()).isTrue();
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

    @Test
    void filtersPublishedVariantsAndRestartsSortedContinuationAfterWithdrawal() throws Exception {
        var zulu = fixture("filter-zulu", false, true, new ProductContent("Zulu", "linen fixture"));
        var alpha = fixture("filter-alpha", false, true, new ProductContent("Alpha", "linen fixture"));
        publishSearchFixture(publicationsToClean, zulu);
        publishSearchFixture(publicationsToClean, alpha);
        String path = StorefrontSearchController.PATH;
        var all = http.getForEntity(path + "?size={size}&colour=BLACK&sort=name-asc",
                JsonNode.class, "Apparel:M");
        assertThat(searchIds(all)).containsExactly(alpha.id().value(), zulu.id().value());
        assertThat(all.getBody().path("items").get(0).size()).isEqualTo(2);
        assertThat(all.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(all.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(searchIds(http.getForEntity(path + "?size={size}", JsonNode.class, "Footwear:UK:7"))).isEmpty();
        assertThat(http.getForEntity(path + "?colour=BLACK&colour=BLACK", JsonNode.class)
                .getStatusCode().value()).isEqualTo(400);
        String original = path + "?q=linen&size=Apparel:M&colour=BLACK&sort=name-asc&pageSize=1";
        var first = http.getForEntity(original, JsonNode.class);
        assertThat(searchIds(first)).containsExactly(alpha.id().value());
        var cursor = first.getBody().path("nextCursor").asText();
        assertThat(java.util.Base64.getUrlDecoder().decode(cursor)[0]).isEqualTo((byte) 2);
        assertCursorProblem(original.replace("Apparel:M", "Apparel:L") + "&cursor={cursor}", 409, cursor, "Apparel:L");
        // BLACK is the only canonical Colour. Removal is a valid criteria change.
        assertCursorProblem(original.replace("&colour=BLACK", "") + "&cursor={cursor}", 409, cursor);
        assertCursorProblem(original.replace("colour=BLACK", "colour=black") + "&cursor={cursor}", 400, cursor, "black");
        assertCursorProblem(original.replace("name-asc", "product-id-asc") + "&cursor={cursor}", 409, cursor);
        assertCursorProblem(path + "?q=linen&pageSize=1&cursor={cursor}", 409, cursor);

        var legacy = http.getForEntity(path + "?q=linen&pageSize=1", JsonNode.class);
        assertThat(legacy.getStatusCode().value()).isEqualTo(200);
        String legacyCursor = legacy.getBody().path("nextCursor").asText();
        assertThat(java.util.Base64.getUrlDecoder().decode(legacyCursor)[0]).isEqualTo((byte) 1);
        assertCursorProblem(original + "&cursor={cursor}", 409, legacyCursor);

        var next = http.getForEntity(original + "&cursor={cursor}", JsonNode.class, cursor);
        assertThat(searchIds(next)).containsExactly(zulu.id().value());
        assertThat(next.getBody().path("nextCursor").isNull()).isTrue();
        withdrawSupportingBinding(zulu, zulu.media().getFirst());
        assertThat(http.getForEntity(original + "&cursor={cursor}", JsonNode.class, cursor)
                .getStatusCode().value()).isEqualTo(409);
    }

    private void assertCursorProblem(String request, int status, String cursor, String... privateCriteria) {
        var response = http.getForEntity(request, JsonNode.class, cursor);
        assertThat(response.getStatusCode().value()).as("cursor problem status").isEqualTo(status);
        var headers = response.getHeaders();
        assertThat(headers.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(headers.getCacheControl()).isEqualTo("no-store");
        assertThat(headers.getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        String correlation = headers.getFirst("X-Correlation-ID");
        assertThat(correlation).isNotNull();
        assertThat(UUID.fromString(correlation).toString()).isEqualTo(correlation);
        var expected = json.createObjectNode().put("type", "about:blank")
                .put("title", status == 400 ? "Bad Request" : "Conflict")
                .put("status", status)
                .put("code", status == 400 ? "INVALID_SEARCH_REQUEST" : "SEARCH_RESTART_REQUIRED")
                .put("correlationId", correlation);
        var problem = response.getBody();
        assertThat(problem).isEqualTo(expected);
        assertThat(problem.has("items")).isFalse();
        assertThat(problem.has("nextCursor")).isFalse();
        String diagnostic = problem.toString() + headers;
        assertThat(diagnostic).doesNotContain(cursor);
        for (String value : privateCriteria) assertThat(diagnostic).doesNotContain(value);
    }

    @Test
    void reusesTwentyOneBoundedVariantsWithoutReloadAndFailsClosedWhenBudgetCannotBeProven() throws Exception {
        var published = maximumFootwearProduct("filter-bound-" + UUID.randomUUID());
        var id = published.id();
        publishSearchFixture(publicationsToClean, published);

        var observed = org.mockito.Mockito.mock(ProductPersistencePort.class,
                org.mockito.AdditionalAnswers.delegatesTo(productStore));
        var source = new PostgresSearchableProductRead(
                composition(observed, jdbc, json, authority, transaction(transactionManager)), jdbc);
        var evidence = source.read(System.nanoTime() + TimeUnit.SECONDS.toNanos(2), true).orElseThrow();
        assertThat(evidence).singleElement().satisfies(product -> assertThat(product.variants()).hasSize(21));
        org.mockito.Mockito.verify(observed).loadAllForFilteredSearch(List.of(id));
        org.mockito.Mockito.verify(observed, org.mockito.Mockito.never()).load(id);

        // A 22nd distinct configuration cannot be admitted by the actual schema.
        // Inject the bounded-port exhaustion outcome and verify the real HTTP boundary.
        org.mockito.Mockito.doReturn(Optional.empty()).when(observed).loadAllForFilteredSearch(List.of(id));
        cleanupFixture.override.set(source);
        try {
            var exhausted = http.getForEntity(StorefrontSearchController.PATH + "?size={size}",
                    JsonNode.class, "Footwear:UK:13");
            assertThat(exhausted.getStatusCode().value()).isEqualTo(503);
            assertThat(exhausted.getBody().path("code").asText()).isEqualTo("SEARCH_UNAVAILABLE");
            assertThat(exhausted.getBody().has("items")).isFalse();
        } finally {
            cleanupFixture.override.set(null);
        }
    }

    @Autowired
    private org.springframework.data.jdbc.core.JdbcAggregateTemplate aggregateTemplate;

    @Test
    void measuresFilteredWorkloadAtNinetyNineOneHundredAndTheOverflowSentinel() throws Exception {
        var retrievedRows = new java.util.concurrent.atomic.AtomicInteger();
        var projectedTuples = new java.util.concurrent.atomic.AtomicInteger();
        var measuredJdbc = org.mockito.Mockito.mock(JdbcClient.class, org.mockito.AdditionalAnswers.delegatesTo(jdbc));
        org.mockito.Mockito.doAnswer(invocation -> measureVariantQuery(invocation.getArgument(0), retrievedRows))
                .when(measuredJdbc).sql(org.mockito.ArgumentMatchers.contains("CROSS JOIN LATERAL"));
        var persistence = new com.enterprise.fashion.ecommerce.product.adapter.out.persistence.PostgresProductPersistenceAdapter(
                aggregateTemplate, measuredJdbc);
        var observed = org.mockito.Mockito.mock(ProductPersistencePort.class,
                org.mockito.AdditionalAnswers.delegatesTo(persistence));
        var windows = new java.util.concurrent.CopyOnWriteArrayList<Integer>();
        org.mockito.Mockito.doAnswer(invocation -> {
            var ids = persistence.findCatalogueCandidateIdsAfter(invocation.getArgument(0), invocation.getArgument(1));
            windows.add(ids.size());
            return ids;
        }).when(observed).findCatalogueCandidateIdsAfter(org.mockito.ArgumentMatchers.nullable(ProductId.class),
                org.mockito.ArgumentMatchers.anyInt());
        var measured = new PostgresSearchableProductRead(
                composition(observed, jdbc, json, authority, transaction(transactionManager)), jdbc);
        try {
            for (int count = 1; count <= 101; count++) {
                var product = maximumFootwearProduct("max-filter-%03d".formatted(count));
                publishSearchFixture(publicationsToClean, product);
                if (count < 99) continue;
                var observation = new AtomicReference<java.util.concurrent.CompletableFuture<WorkloadCompletion>>();
                var probe = org.mockito.Mockito.mock(PostgresSearchableProductRead.class,
                        org.mockito.AdditionalAnswers.delegatesTo(measured));
                org.mockito.Mockito.doAnswer(invocation -> {
                    var completion = observation.getAndSet(null);
                    if (completion == null) return Optional.empty();
                    long deadline = invocation.getArgument(0);
                    boolean confirmed = false;
                    try {
                        var view = measured.read(deadline, true);
                        view.ifPresent(items -> {
                            assertThat(items).allSatisfy(item -> assertThat(item.variants()).hasSize(21));
                            projectedTuples.set(items.stream().mapToInt(item -> item.variants().size()).sum());
                        });
                        confirmed = true;
                        return view;
                    } finally {
                        completion.complete(new WorkloadCompletion(Thread.currentThread(), confirmed,
                                System.nanoTime() >= deadline || Thread.currentThread().isInterrupted()));
                    }
                }).when(probe).read(org.mockito.ArgumentMatchers.anyLong(), org.mockito.ArgumentMatchers.eq(true));
                cleanupFixture.installWorkload(probe, json);
                String path = StorefrontSearchController.PATH + "?size={size}&pageSize=50";
                var first = verifyWorkloadPage("first", count, 1, path, new Object[]{"Footwear:UK:13"},
                        windows, retrievedRows, projectedTuples, observed, observation);
                if (first.getStatusCode().value() == 200) {
                    var cursor = first.getBody().path("nextCursor").asText();
                    assertThat(cursor).isNotBlank();
                    verifyWorkloadPage("continuation", count, 51, path + "&cursor={cursor}",
                            new Object[]{"Footwear:UK:13", cursor}, windows, retrievedRows, projectedTuples, observed,
                            observation);
                }
                cleanupFixture.removeWorkload();
            }
        } finally {
            cleanupFixture.removeWorkload();
        }
    }

    private record WorkloadCompletion(Thread worker, boolean cleanupConfirmed, boolean deadlineElapsedOrInterrupted) {}

    private org.springframework.http.ResponseEntity<JsonNode> verifyWorkloadPage(String page, int candidates, int firstId,
            String path, Object[] parameters,
            List<Integer> windows, AtomicInteger retrievedRows, AtomicInteger projectedTuples,
            ProductPersistencePort observed,
            AtomicReference<java.util.concurrent.CompletableFuture<WorkloadCompletion>> observation) throws Exception {
        windows.clear();
        retrievedRows.set(0);
        projectedTuples.set(0);
        org.mockito.Mockito.clearInvocations(observed);
        var read = new java.util.concurrent.CompletableFuture<WorkloadCompletion>();
        assertThat(observation.compareAndSet(null, read)).isTrue();
        long start = System.nanoTime();
        var response = http.getForEntity(path, JsonNode.class, parameters);
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        int status = response.getStatusCode().value();
        // The deadline may be reached before the worker calls Product. Close the probe
        // if it was never claimed so no late worker can update these request's counters.
        boolean readNotEntered = observation.compareAndSet(read, null);
        WorkloadCompletion completion = readNotEntered ? null : read.get(5, TimeUnit.SECONDS);
        if (completion != null) {
            assertThat(completion.worker().join(Duration.ofSeconds(5))).as("workload worker terminated").isTrue();
        }
        int retrieved = retrievedRows.get();
        int projected = projectedTuples.get();
        List<Integer> expectedWindows = List.of(25, 25, 25, candidates - 75);
        assertThat(windows.size()).isLessThanOrEqualTo(expectedWindows.size());
        assertThat(windows).containsExactlyElementsOf(expectedWindows.subList(0, windows.size()));
        assertThat(retrieved).isBetween(0, Math.min(candidates, 100) * 22);
        assertThat(projected).isBetween(0, Math.min(candidates, 100) * 21);
        assertThat(projected).isLessThanOrEqualTo(retrieved);
        org.mockito.Mockito.verify(observed, org.mockito.Mockito.never())
                .load(org.mockito.ArgumentMatchers.any(ProductId.class));
        org.mockito.Mockito.verify(observed, org.mockito.Mockito.never())
                .loadAll(org.mockito.ArgumentMatchers.anyList());
        org.mockito.Mockito.verify(observed, org.mockito.Mockito.atMostOnce())
                .loadAllForFilteredSearch(org.mockito.ArgumentMatchers.anyList());

        String outcome;
        if (candidates == 101 && windows.equals(expectedWindows)) {
            outcome = "overflow";
            assertUnavailableWithoutItems(response);
            assertThat(retrieved).isZero();
            assertThat(projected).isZero();
            org.mockito.Mockito.verify(observed, org.mockito.Mockito.never())
                    .loadAllForFilteredSearch(org.mockito.ArgumentMatchers.anyList());
        } else if (status == 200) {
            outcome = "complete";
            assertThat(candidates).isLessThanOrEqualTo(100);
            assertThat(completion).as("successful workload reached the Product read").isNotNull();
            assertThat(completion.cleanupConfirmed()).isTrue();
            assertThat(completion.deadlineElapsedOrInterrupted()).isFalse();
            assertThat(windows).containsExactlyElementsOf(expectedWindows);
            assertThat(retrieved).isEqualTo(candidates * 21);
            assertThat(projected).isEqualTo(candidates * 21);
            org.mockito.Mockito.verify(observed).loadAllForFilteredSearch(java.util.stream.IntStream
                    .rangeClosed(1, candidates).mapToObj(id -> new ProductId("max-filter-%03d".formatted(id))).toList());
            assertThat(searchIds(response)).containsExactlyElementsOf(java.util.stream.IntStream
                    .rangeClosed(firstId, Math.min(candidates, firstId + 49))
                    .mapToObj(id -> "max-filter-%03d".formatted(id)).toList());
            if (firstId > 1) assertThat(response.getBody().path("nextCursor").isNull()).isTrue();
        } else {
            assertUnavailableWithoutItems(response);
            outcome = retrieved < candidates * 21 ? "unavailable-before-complete-retrieval"
                    : projected < candidates * 21 ? "unavailable-before-complete-projection"
                    : "unavailable-after-complete-projection";
            if (candidates == 101) {
                assertThat(retrieved).isZero();
                assertThat(projected).isZero();
            }
        }
        System.out.printf(("FILTER-D workload page=%s candidates=%d windows=%s retrievedRows=%d projectedTuples=%d "
                + "http=%d elapsedMs=%d outcome=%s deadlineElapsedOrInterrupted=%s cleanup=%s hasItems=%s%n"),
                page, candidates, windows, retrieved, projected, status, durationMs, outcome,
                completion == null ? "not observed" : completion.deadlineElapsedOrInterrupted(),
                completion == null ? "read not entered" : completion.cleanupConfirmed() ? "confirmed" : "unconfirmed",
                response.getBody().has("items"));
        return response;
    }

    private JdbcClient.StatementSpec measureVariantQuery(String sql, java.util.concurrent.atomic.AtomicInteger retrievedRows) {
        var statement = jdbc.sql(sql);
        var measured = org.mockito.Mockito.mock(JdbcClient.StatementSpec.class,
                org.mockito.AdditionalAnswers.delegatesTo(statement));
        org.mockito.Mockito.doAnswer(invocation -> {
            statement.param("ids", invocation.getArgument(1, Object.class));
            return measured;
        }).when(measured).param(org.mockito.ArgumentMatchers.eq("ids"), org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.doAnswer(invocation -> {
            var actual = statement.query(invocation.getArgument(0, Class.class));
            var query = org.mockito.Mockito.mock(JdbcClient.MappedQuerySpec.class,
                    org.mockito.AdditionalAnswers.delegatesTo(actual));
            org.mockito.Mockito.doAnswer(read -> {
                var rows = actual.list();
                retrievedRows.addAndGet(rows.size());
                return rows;
            }).when(query).list();
            return query;
        }).when(measured).query(org.mockito.ArgumentMatchers.any(Class.class));
        return measured;
    }

    private void assertUnavailableWithoutItems(org.springframework.http.ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().path("code").asText()).isEqualTo("SEARCH_UNAVAILABLE");
        assertThat(response.getBody().has("items")).isFalse();
        assertThat(response.getBody().has("nextCursor")).isFalse();
    }

    private Product maximumFootwearProduct(String identifier) throws Exception {
        var id = new ProductId(identifier);
        var draft = new Product(id, ProductFamily.FOOTWEAR, ProductAttributeStandard.INITIAL, true, true);
        products.create(draft);
        var image = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", image);
        var asset = ingestion.ingest(id, image.toByteArray());
        var media = new ProductMedia("hero-" + UUID.randomUUID(), id, null, asset.assetRevision(),
                "https://media.example/footwear.png", "Footwear");
        var variants = new java.util.ArrayList<ProductVariant>();
        for (int half = 6; half <= 26; half++) {
            var size = ProductSize.footwear("UK", java.math.BigDecimal.valueOf(half).divide(java.math.BigDecimal.valueOf(2)));
            variants.add(new ProductVariant(new ProductVariantId(identifier + "-variant-" + half), id,
                    new VariantConfiguration(ProductFamily.FOOTWEAR, ProductAttributeStandard.INITIAL,
                            true, true, size, new ProductColour("BLACK")), null, null));
        }
        updates.update(new UpdateDraftProduct.Command(id, draft.revision(), new ProductContent("Shoe", "Black shoe"),
                variants, List.of(media)));
        var published = products.load(id).orElseThrow();
        bindings.bind(new BindProductImageAssociation.Command(id, published.revision(), media.id(), published.revision(),
                asset.assetId(), asset.assetRevision(), asset.sha256(), null));
        authority.subjects.put(id, List.of(new MediaSubject(media.id(), asset.assetId().toString(),
                asset.assetRevision(), published.revision(), null)));
        return published;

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

}
