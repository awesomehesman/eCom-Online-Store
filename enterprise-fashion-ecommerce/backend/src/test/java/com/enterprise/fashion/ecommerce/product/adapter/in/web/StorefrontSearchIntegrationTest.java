package com.enterprise.fashion.ecommerce.product.adapter.in.web;

import com.enterprise.fashion.ecommerce.EnterpriseFashionEcommerceApplication;
import com.enterprise.fashion.ecommerce.cart.application.ControlledCart.Outcome;
import com.enterprise.fashion.ecommerce.category.adapter.out.persistence.PostgresCategoryLifecycleStore;
import com.enterprise.fashion.ecommerce.category.application.api.SearchCategoryEvidence;
import com.enterprise.fashion.ecommerce.category.application.operation.CategoryLifecycleOperations;
import com.enterprise.fashion.ecommerce.category.application.query.ObserveSearchCategoryEvidence;
import com.enterprise.fashion.ecommerce.category.qualification.CategoryJdbcObservation;
import com.enterprise.fashion.ecommerce.inventory.application.api.ControlledReservationRecovery.Binding;
import com.enterprise.fashion.ecommerce.pricing.application.api.SearchBasePriceEvidence;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePriceAuthorizationPort;
import com.enterprise.fashion.ecommerce.pricing.application.port.out.BasePricePersistencePort;
import com.enterprise.fashion.ecommerce.pricing.application.query.ObserveSearchBasePrices;
import com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.ControlledComposition;
import com.enterprise.fashion.ecommerce.product.adapter.in.web.ControlledProductPublicationIntegrationTest.SearchCleanupExercise;
import com.enterprise.fashion.ecommerce.product.adapter.out.persistence.PostgresSearchableProductRead;
import com.enterprise.fashion.ecommerce.product.application.evidence.ProductPublicationEvidence.*;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPersistencePort;
import com.enterprise.fashion.ecommerce.product.application.port.out.ProductPublicationOperationStore.Action;
import com.enterprise.fashion.ecommerce.product.application.usecase.*;
import com.enterprise.fashion.ecommerce.product.application.usecase.ProductPublicationOperations.*;
import com.enterprise.fashion.ecommerce.product.application.visibility.ProductVisibilityReadiness;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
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
import org.springframework.transaction.support.TransactionTemplate;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Autowired
    private BasePricePersistencePort basePrices;

    @Test
    void priceSearchUsesExactInclusiveBoundsAndSameEligibleVariant(CapturedOutput output) throws Exception {
        var first = fixture("price-search-alpha", false, true, new ProductContent("Alpha", "pricecoat"));
        var second = fixture("price-search-bravo", false, true, new ProductContent("Bravo", "pricecoat"));
        var missing = fixture("price-search-missing", false, true, new ProductContent("Missing", "pricecoat"));
        var withdrawn = fixture("price-search-withdrawn", false, true, new ProductContent("Withdrawn", "pricecoat"));
        var observed = new AtomicInteger();
        installPrice(() -> { }, observed);
        try {
            for (var product : List.of(first, second, missing, withdrawn)) {
                publishSearchFixture(publicationsToClean, product);
            }
            assignSearchPrice(first, ProductSize.apparel("M"), "25.00000000000000000001");
            assignSearchPrice(first, ProductSize.apparel("L"), "80");
            assignSearchPrice(second, ProductSize.apparel("M"), "80");
            assignSearchPrice(second, ProductSize.apparel("L"), "25");
            var withdrawnHead = commercial.price(withdrawn.id(), withdrawn.variants().getFirst().id(),
                    BasePriceAuthorizationPort.Action.INITIALIZE, null, "25");
            commercial.price(withdrawn.id(), withdrawn.variants().getFirst().id(),
                    BasePriceAuthorizationPort.Action.WITHDRAW, withdrawnHead, null);
            assertThat(searchIds(priceRequest("minPrice=26"))).containsExactly(first.id().value(), second.id().value());
            assertThat(searchIds(priceRequest("maxPrice=25"))).containsExactly(second.id().value());
            assertThat(searchIds(priceRequest("minPrice=25&maxPrice=25"))).containsExactly(second.id().value());
            var combined = priceRequest("q=pricecoat&size=Apparel:M&colour=BLACK&minPrice=25&maxPrice=26");
            assertThat(searchIds(combined)).containsExactly(first.id().value());
            assertThat(combined.getBody().path("items").get(0).size()).isEqualTo(2);
            assertThat(combined.getHeaders().getCacheControl()).isEqualTo("no-store");
            assertThat(combined.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
            assertThat(combined.getBody().toString()).doesNotContain("25.00000000000000000001",
                    first.variants().stream().filter(v -> ProductSize.apparel("M").equals(v.configuration().size()))
                            .findFirst().orElseThrow().id().value(), withdrawnHead);
            int before = observed.get();
            assertThat(searchIds(priceRequest("q=unmatched-price-fixture&minPrice=0"))).isEmpty();
            assertThat(observed.get()).isEqualTo(before);
            for (String invalid : List.of("currency=ZAR", "minPrice=25", "minPrice=25&currency=USD",
                    "minPrice=025&currency=ZAR", "minPrice=-25&currency=ZAR", "minPrice=1e1&currency=ZAR",
                    "minPrice=25&minPrice=26&currency=ZAR", "minPrice=26&maxPrice=25&currency=ZAR",
                    "minPrice=25&currency=ZAR&currency=ZAR", "minPrice=1234567890123456789012345678901&currency=ZAR",
                    "minPrice=0.1234567890123456789012345678901&currency=ZAR", "minPrice=%EF%BC%92&currency=ZAR")) {
                assertThat(http.getForEntity(StorefrontSearchController.PATH + "?" + invalid, JsonNode.class)
                        .getStatusCode().value()).as(invalid).isEqualTo(400);
            }
            assertThat(observed.get()).isEqualTo(before);
            assertThat(output.getAll()).doesNotContain("25.00000000000000000001");
        } finally {
            cleanupFixture.removeWorkload();
        }
    }

    @Test
    void priceCursorContinuesUnderEquivalentBoundsAndRejectsStaleResults() throws Exception {
        var first = fixture("price-cursor-alpha");
        var second = fixture("price-cursor-bravo");
        publishSearchFixture(publicationsToClean, first);
        publishSearchFixture(publicationsToClean, second);
        assignSearchPrice(first, 0, "25");
        assignSearchPrice(second, 0, "25");
        installPrice(() -> { }, new AtomicInteger());
        try {
            var page = priceRequest("minPrice=25.0&pageSize=1");
            assertThat(searchIds(page)).containsExactly(first.id().value());
            String cursor = page.getBody().path("nextCursor").asText();
            assertThat(java.util.Base64.getUrlDecoder().decode(cursor)[0]).isEqualTo((byte) 3);
            assertThat(searchIds(priceRequest("minPrice=25.00&pageSize=1&cursor=" + cursor)))
                    .containsExactly(second.id().value());
            assertThat(priceRequest("minPrice=24&pageSize=1&cursor=" + cursor).getStatusCode().value())
                    .isEqualTo(409);
            assertThat(priceRequest("minPrice=25&pageSize=1&cursor=malformed").getStatusCode().value())
                    .isEqualTo(400);
            var bytes = java.util.Base64.getUrlDecoder().decode(cursor);
            bytes[1] = 'X';
            String forged = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            assertThat(priceRequest("minPrice=25&pageSize=1&cursor=" + forged).getStatusCode().value()).isEqualTo(409);
            bytes[0] = 4;
            String unknown = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            assertThat(priceRequest("minPrice=25&pageSize=1&cursor=" + unknown).getStatusCode().value()).isEqualTo(400);
            var legacy = http.getForEntity(StorefrontSearchController.PATH + "?q=coat&pageSize=1", JsonNode.class);
            assertThat(searchIds(legacy)).containsExactly(first.id().value());
            assertThat(priceRequest("minPrice=25&pageSize=1&cursor=" + legacy.getBody().path("nextCursor").asText())
                    .getStatusCode().value()).isEqualTo(409);
            assertThat(http.getForEntity(StorefrontSearchController.PATH + "?q=coat&pageSize=1&cursor=" + cursor,
                    JsonNode.class).getStatusCode().value()).isEqualTo(409);
            withdrawSupportingBinding(first, first.media().getFirst());
            assertThat(priceRequest("minPrice=25&pageSize=1&cursor=" + cursor).getStatusCode().value())
                    .isEqualTo(409);
        } finally {
            cleanupFixture.removeWorkload();
        }
    }

    @Test
    void committedPriceAndProductChangesInvalidateCrossOwnerEvidence() throws Exception {
        var product = fixture("price-race-existing");
        var unobserved = fixture("price-race-new");
        var initiallyMissing = fixture("price-race-missing");
        var changed = fixture("price-race-change-back");
        publishSearchFixture(publicationsToClean, product);
        publishSearchFixture(publicationsToClean, initiallyMissing);
        var variant = product.variants().getFirst().id();
        var original = commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.INITIALIZE, null, "25");
        var replacement = new AtomicReference<>(original);
        var mutation = new AtomicReference<Runnable>(() -> { });
        installPrice(() -> mutation.getAndSet(() -> { }).run(), new AtomicInteger());
        try {
            mutation.set(() -> replacement.set(commercial.price(product.id(), variant,
                    BasePriceAuthorizationPort.Action.REPLACE, original, "25.00")));
            assertUnavailableWithoutItems(priceRequest("minPrice=0"));
            mutation.set(() -> assignSearchPrice(initiallyMissing, 0, "25"));
            assertUnavailableWithoutItems(priceRequest("minPrice=0"));
            mutation.set(() -> commercial.price(product.id(), variant, BasePriceAuthorizationPort.Action.WITHDRAW,
                    replacement.get(), null));
            assertUnavailableWithoutItems(priceRequest("minPrice=0"));
            assertThat(searchIds(priceRequest("minPrice=0"))).containsExactly(initiallyMissing.id().value());
            mutation.set(() -> publishSearchFixture(publicationsToClean, unobserved));
            assertUnavailableWithoutItems(priceRequest("minPrice=0"));
            mutation.set(() -> {
                setLifecycle(changed, "ARCHIVED");
                setLifecycle(changed, "DRAFT");
            });
            assertUnavailableWithoutItems(priceRequest("minPrice=0"));
            mutation.set(() -> updates.update(new UpdateDraftProduct.Command(changed.id(), changed.revision(),
                    new ProductContent("Revised coat", "New fixture text"), changed.variants(), changed.media())));
            assertUnavailableWithoutItems(priceRequest("minPrice=0"));
            mutation.set(() -> withdrawSupportingBinding(initiallyMissing, initiallyMissing.media().getFirst()));
            assertUnavailableWithoutItems(priceRequest("minPrice=0"));
            assertThat(searchIds(priceRequest("minPrice=0"))).isEmpty();
        } finally {
            cleanupFixture.removeWorkload();
        }
    }

    @Test
    void unresolvedPriceEvidenceCannotSilentlyOmitCandidate() throws Exception {
        var product = fixture("price-unresolved");
        publishSearchFixture(publicationsToClean, product);
        var subject = new com.enterprise.fashion.ecommerce.pricing.domain.model.VariantBasePriceAssignment.Subject(
                product.id().value(), product.variants().getFirst().id().value());
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                basePrices.initialize(subject, UUID.randomUUID().toString(),
                        new com.enterprise.fashion.ecommerce.pricing.domain.model.Money(
                                new java.math.BigDecimal("25"),
                                com.enterprise.fashion.ecommerce.pricing.domain.model.Currency.ZAR)));
        installPrice(() -> { }, new AtomicInteger());
        try {
            assertUnavailableWithoutItems(priceRequest("minPrice=0"));
        } finally {
            cleanupFixture.removeWorkload();
        }
    }

    @Autowired
    private javax.sql.DataSource priceTestDataSource;

    @Test
    void priceSearchDeadlineContainsPostgresConnectionAcquisitionAndReusesConfirmedCapacity() throws Exception {
        var product = fixture("price-acquisition");
        publishSearchFixture(publicationsToClean, product);
        assignSearchPrice(product, 0, "25");
        var hikari = priceTestDataSource.unwrap(com.zaxxer.hikari.HikariDataSource.class);
        var owner = new ObserveSearchBasePrices(basePrices, transactionManager);
        var ready = new CountDownLatch(2);
        var enter = new CountDownLatch(1);
        var finished = new CountDownLatch(2);
        var owners = new AtomicInteger();
        var deadlines = new java.util.concurrent.ConcurrentLinkedQueue<Long>();
        var loans = new java.util.ArrayList<java.sql.Connection>();
        cleanupFixture.installPrice((subjects, deadline) -> {
            if (owners.incrementAndGet() > 2) return owner.observe(subjects, deadline);
            deadlines.add(deadline);
            ready.countDown();
            try {
                if (!enter.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture acquisition release missing");
                return owner.observe(subjects, deadline);
            } catch (InterruptedException expired) {
                Thread.currentThread().interrupt();
                return new SearchBasePriceEvidence.Unavailable();
            } finally {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                finished.countDown();
            }
        }, (phase, elapsed) -> { }, json);
        try (var clients = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = clients.submit(() -> priceRequest("minPrice=0"));
            var second = clients.submit(() -> priceRequest("minPrice=0"));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            for (int index = 0; index < hikari.getMaximumPoolSize(); index++) loans.add(hikari.getConnection());
            enter.countDown();
            long observeUntil = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
            while (hikari.getHikariPoolMXBean().getThreadsAwaitingConnection() < 2
                    && System.nanoTime() < observeUntil) Thread.onSpinWait();
            assertThat(hikari.getHikariPoolMXBean().getThreadsAwaitingConnection()).isEqualTo(2);
            assertThat(deadlines).hasSize(2);
            assertThat(priceRequest("minPrice=0").getStatusCode().value()).isEqualTo(429);
            assertUnavailableWithoutItems(first.get(5, TimeUnit.SECONDS));
            assertUnavailableWithoutItems(second.get(5, TimeUnit.SECONDS));
            assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(hikari.getHikariPoolMXBean().getThreadsAwaitingConnection()).isZero();
            for (var connection : loans) connection.close();
            loans.clear();
            assertThat(searchIds(priceRequest("minPrice=0"))).containsExactly(product.id().value());
        } finally {
            enter.countDown();
            for (var connection : loans) connection.close();
            cleanupFixture.removeWorkload();
        }
    }

    @Test
    void priceSearchConfirmsPostgresCancellationButQuarantinesLostConnections() throws Exception {
        var product = fixture("price-cleanup");
        publishSearchFixture(publicationsToClean, product);
        var variant = product.variants().getFirst().id();
        assignSearchPrice(product, 0, "25");
        var interrupted = org.mockito.Mockito.mock(BasePricePersistencePort.class,
                org.mockito.AdditionalAnswers.delegatesTo(basePrices));
        var entered = new java.util.concurrent.LinkedBlockingQueue<Integer>();
        var completion = new java.util.concurrent.LinkedBlockingQueue<SearchBasePriceEvidence.Result>();
        org.mockito.Mockito.doAnswer(call -> {
            entered.add(jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single());
            jdbc.sql("SELECT 1 FROM pg_sleep(5)").query(Integer.class).single();
            throw new AssertionError("The exercised database operation was not cancelled or terminated");
        }).when(interrupted).readSearchHeads(org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.anyLong());
        var owner = new ObserveSearchBasePrices(interrupted, transactionManager);
        cleanupFixture.installPrice((subjects, deadline) -> {
            var result = owner.observe(subjects, deadline);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            completion.add(result);
            return result;
        }, (phase, elapsed) -> { }, json);
        try (var clients = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String operation : List.of("pg_cancel_backend", "pg_terminate_backend", "pg_terminate_backend")) {
                var pending = clients.submit(() -> priceRequest("minPrice=0"));
                Integer pid = entered.poll(3, TimeUnit.SECONDS);
                assertThat(pid).isNotNull();
                long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(250);
                boolean executing;
                do {
                    executing = jdbc.sql("SELECT EXISTS (SELECT 1 FROM pg_stat_activity "
                                    + "WHERE pid=:pid AND wait_event='PgSleep' AND state='active')")
                            .param("pid", pid).query(Boolean.class).single();
                } while (!executing && System.nanoTime() < until);
                assertThat(executing).isTrue();
                assertThat(jdbc.sql("SELECT " + operation + "(:pid)").param("pid", pid)
                        .query(Boolean.class).single()).isTrue();
                assertUnavailableWithoutItems(pending.get(5, TimeUnit.SECONDS));
                assertThat(completion.poll(3, TimeUnit.SECONDS)).isInstanceOf(
                        operation.equals("pg_cancel_backend") ? SearchBasePriceEvidence.Unavailable.class
                                : SearchBasePriceEvidence.CleanupUnconfirmed.class);
            }
            assertThat(priceRequest("minPrice=0").getStatusCode().value()).isEqualTo(429);
        } finally {
            cleanupFixture.removeWorkload();
        }
        installPrice(() -> { }, new AtomicInteger());
        try {
            String id = searchIds(priceRequest("minPrice=25")).getFirst();
            assertThat(id).isEqualTo(product.id().value());
            assertThat(commercialGet(commercialRoute(new ProductId(id), variant)).path("variantId").asText())
                    .isEqualTo(variant.value());
            withdrawSupportingBinding(product, product.media().getFirst());
            assertThat(http.getForEntity(commercialRoute(new ProductId(id), variant), JsonNode.class)
                    .getStatusCode().value()).isEqualTo(404);
        } finally {
            cleanupFixture.removeWorkload();
        }
    }

    private record PricePhaseTiming(SearchStorefrontProducts.Phase phase, long elapsed) {}

    @Test
    void priceSearchMeasuresFullDensityAndOverflowWithoutPartialItems() throws Exception {
        var population = new ArrayList<Product>();
        for (int index = 1; index <= 100; index++) {
            var product = maximumFootwearProduct("price-dense-%03d".formatted(index));
            publishSearchFixture(publicationsToClean, product);
            population.add(product);
        }
        seedDensePrices(population, (product, variant) -> 25);
        var workload = measureSearchWorkload();
        var projected = new AtomicInteger();
        var read = org.mockito.Mockito.mock(PostgresSearchableProductRead.class,
                org.mockito.AdditionalAnswers.delegatesTo(workload.read()));
        org.mockito.Mockito.doAnswer(call -> {
            var result = workload.read().observePriceSearch(call.getArgument(0), call.getArgument(1));
            result.ifPresent(snapshot -> projected.set(snapshot.products().stream()
                    .mapToInt(candidate -> candidate.variants().size()).sum()));
            return result;
        }).when(read).observePriceSearch(org.mockito.ArgumentMatchers.any(UUID.class), org.mockito.ArgumentMatchers.anyLong());
        var owner = new ObserveSearchBasePrices(basePrices, transactionManager);
        var counts = new java.util.concurrent.CopyOnWriteArrayList<SearchBasePriceEvidence.Accounting>();
        var worker = new AtomicReference<Thread>();
        var requestDeadline = new java.util.concurrent.atomic.AtomicLong();
        var serverThroughEncoding = new java.util.concurrent.atomic.AtomicLong(-1);
        var measuredPhases = new java.util.concurrent.ConcurrentLinkedQueue<PricePhaseTiming>();
        cleanupFixture.installPrice(read, (exact, deadline) -> {
            long prior = requestDeadline.compareAndExchange(0, deadline);
            assertThat(prior == 0 || prior == deadline).isTrue();
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(TransactionSynchronizationManager.hasResource(priceTestDataSource)).isFalse();
            var result = owner.observe(exact, deadline);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(TransactionSynchronizationManager.hasResource(priceTestDataSource)).isFalse();
            if (result instanceof SearchBasePriceEvidence.Batch batch) counts.add(batch.accounting());
            return result;
        }, (phase, elapsed) -> {
            worker.set(Thread.currentThread());
            if (phase == SearchStorefrontProducts.Phase.ENCODING) {
                serverThroughEncoding.set(System.nanoTime() - requestDeadline.get() + TimeUnit.MILLISECONDS.toNanos(500));
            }
            measuredPhases.add(new PricePhaseTiming(phase, elapsed));
        }, json);
        // Track cumulative workload across all requests
        var cumulativeSubjects = new java.util.concurrent.atomic.AtomicLong();
        var cumulativeResultRows = new java.util.concurrent.atomic.AtomicLong();
        var cumulativeMatchedRows = new java.util.concurrent.atomic.AtomicLong();
        var cumulativeProjectedBytes = new java.util.concurrent.atomic.AtomicLong();
        var cumulativeBatches = new java.util.concurrent.atomic.AtomicInteger();
        var allDistinctIds = new java.util.LinkedHashSet<String>();

        try {
            for (int sample = 1; sample <= 3; sample++) {
                // C25: Mandatory success for population 100 - first page
                var firstPage = measuredPricePage("100-first-" + sample, "minPrice=25&pageSize=50", 1, 100,
                        workload, projected, counts, worker, requestDeadline, serverThroughEncoding, measuredPhases);

                // MANDATORY: HTTP 200 for population 100 - no conditional acceptance
                assertThat(firstPage.getStatusCode().value())
                        .as("C25: Dense first page %d must succeed with HTTP 200", sample)
                        .isEqualTo(200);

                // MANDATORY: Exactly 50 first-page items
                var firstPageIds = searchIds(firstPage);
                assertThat(firstPageIds)
                        .as("C25: First page %d must return exactly 50 items", sample)
                        .hasSize(50)
                        .containsExactlyElementsOf(java.util.stream.IntStream.range(1, 51)
                                .mapToObj(index -> "price-dense-%03d".formatted(index)).toList());

                // MANDATORY: Nonempty cursor v3
                String cursor = firstPage.getBody().path("nextCursor").asText();
                assertThat(cursor).as("C25: First page %d must have cursor v3", sample).isNotBlank();
                assertThat(java.util.Base64.getUrlDecoder().decode(cursor)[0])
                        .as("C25: Cursor must be version 3").isEqualTo((byte) 3);

                // Track first page workload
                assertThat(counts).as("C25: First page must have exactly 2 Pricing batches").hasSize(2);
                for (var accounting : counts) {
                    cumulativeSubjects.addAndGet(accounting.subjectObservations());
                    cumulativeResultRows.addAndGet(accounting.resultRows());
                    cumulativeMatchedRows.addAndGet(accounting.matchedRows());
                    cumulativeProjectedBytes.addAndGet(accounting.projectedBytes());
                    cumulativeBatches.incrementAndGet();
                }
                allDistinctIds.addAll(firstPageIds);

                // MANDATORY: Execute continuation unconditionally
                var continuation = measuredPricePage("100-continuation-" + sample,
                        "minPrice=25&pageSize=50&cursor=" + cursor, 51, 100,
                        workload, projected, counts, worker, requestDeadline, serverThroughEncoding, measuredPhases);

                // MANDATORY: HTTP 200 for continuation
                assertThat(continuation.getStatusCode().value())
                        .as("C25: Dense continuation page %d must succeed with HTTP 200", sample)
                        .isEqualTo(200);

                // MANDATORY: Exactly 50 continuation items
                var continuationIds = searchIds(continuation);
                assertThat(continuationIds)
                        .as("C25: Continuation page %d must return exactly 50 items", sample)
                        .hasSize(50)
                        .containsExactlyElementsOf(java.util.stream.IntStream.range(51, 101)
                                .mapToObj(index -> "price-dense-%03d".formatted(index)).toList());

                // Track continuation workload
                assertThat(counts).as("C25: Continuation must have exactly 2 Pricing batches").hasSize(2);
                for (var accounting : counts) {
                    cumulativeSubjects.addAndGet(accounting.subjectObservations());
                    cumulativeResultRows.addAndGet(accounting.resultRows());
                    cumulativeMatchedRows.addAndGet(accounting.matchedRows());
                    cumulativeProjectedBytes.addAndGet(accounting.projectedBytes());
                    cumulativeBatches.incrementAndGet();
                }
                allDistinctIds.addAll(continuationIds);

                // Per-pair validation: exactly 100 distinct IDs
                assertThat(allDistinctIds)
                        .as("C32: Sample %d must cover exactly 100 distinct products", sample)
                        .hasSize(100);
                allDistinctIds.clear();
            }

            // C25: Verify cumulative workload accounting across all 6 pages (3 pairs × 2 pages × 2 batches)
            // Each page has 2 batches of 2100 subjects each
            assertThat(cumulativeBatches.get())
                    .as("C25: Must have exactly 12 Pricing batches (6 pages × 2 batches)")
                    .isEqualTo(12);
            assertThat(cumulativeSubjects.get())
                    .as("C25: Cumulative subject observations must be 25,200 (12 batches × 2,100)")
                    .isEqualTo(25200);
            assertThat(cumulativeResultRows.get())
                    .as("C25: Cumulative result rows must be 25,200")
                    .isEqualTo(25200);
            assertThat(cumulativeMatchedRows.get())
                    .as("C25: Cumulative matched rows must be 75,600 (12 batches × 6,300)")
                    .isEqualTo(75600);
            assertThat(cumulativeProjectedBytes.get())
                    .as("C25: Cumulative projection bytes must be bounded")
                    .isBetween(1L, 12L * 2100 * 1024);

            // C26: Overflow test - population 101 must fail closed
            publishSearchFixture(publicationsToClean, maximumFootwearProduct("price-dense-101"));
            var overflow = measuredPricePage("101-overflow", "minPrice=25&pageSize=50", 1, 101,
                    workload, projected, counts, worker, requestDeadline, serverThroughEncoding, measuredPhases);

            // MANDATORY: HTTP 503 for overflow
            assertThat(overflow.getStatusCode().value())
                    .as("C26: Overflow (101 candidates) must return HTTP 503")
                    .isEqualTo(503);
            assertUnavailableWithoutItems(overflow);

            // C26: No unnecessary Pricing observations when candidate overflow established early
            // If overflow detected during candidate windows, Pricing should not be invoked
            var windows = workload.windows();
            if (windows.equals(List.of(25, 25, 25, 26))) {
                assertThat(requestDeadline.get()).as("Overflow never enters Pricing").isZero();
                assertThat(counts).isEmpty();
                assertThat(overflow.getBody().path("items").size()).isZero();
            }
        } finally {
            cleanupFixture.removeWorkload();
        }
    }

    @Test
    void denseCategoryPriceSearchQualifiesCompositionAndOverflow() throws Exception {
        UUID category = createAndEnableCategory("Dense footwear");
        UUID other = createAndEnableCategory("Other footwear");
        var population = new ArrayList<Product>();
        for (int index = 1; index <= 100; index++) {
            var product = maximumFootwearProduct("category-dense-%03d".formatted(index),
                    new ProductContent("Shoe %03d".formatted(101 - index), "Black dense shoe"));
            publishSearchFixture(publicationsToClean, product);
            population.add(product);
            assignProductToCategory(product.id().value(), category);
        }
        var ids = population.stream().map(product -> product.id().value()).toList();
        seedDensePrices(population, (product, variant) -> {
            boolean last = product.id().value().endsWith("-100");
            if ((last || product.id().value().endsWith("-099")) && variant.id().value().endsWith("-26")) return 80;
            return last ? 26 : 25;
        });

        var variantOverflow = new java.util.concurrent.atomic.AtomicBoolean();
        // The schema disallows a 22nd valid configuration. Make PostgreSQL return a 22nd
        // row for one owner through the real guarded projection, without changing the schema.
        var workload = measureSearchWorkload(sql -> variantOverflow.get() ? sql.replace(
                "FROM product.product_variant WHERE product_id = c.product_id",
                """
                FROM product.product_variant pv
                CROSS JOIN LATERAL generate_series(1, CASE WHEN pv.variant_id = 'category-dense-001-variant-6'
                    THEN 2 ELSE 1 END) AS overflow_copy
                WHERE pv.product_id = c.product_id
                """) : sql);
        var probe = new DenseCategoryProbe(workload);
        try {
            String criteria = "categoryId=" + category + "&minPrice=25&maxPrice=26&pageSize=50";
            String cursor = probe.page("T01-first", criteria, 200, ids.subList(0, 50), ids, references(population, null));
            assertThat(cursor).isNotBlank();
            assertThat(java.util.Base64.getUrlDecoder().decode(cursor)[0]).isEqualTo((byte) 4);
            assertThat(probe.page("T03-final", criteria + "&cursor=" + cursor, 200, ids.subList(50, 100),
                    ids, references(population, null))).isNull();

            probe.page("T03-cross-category", criteria.replace(category.toString(), other.toString()) + "&cursor=" + cursor,
                    409, List.of(), ids, List.of());

            String combined = criteria + "&q=dense&size=Footwear:UK:13&colour=BLACK&sort=name-asc";
            var ordered = ids.subList(0, 98).reversed();
            var sizeReferences = references(population, "-26");
            String sortedCursor = probe.page("T02-first", combined, 200, ordered.subList(0, 50), ids, sizeReferences);
            assertThat(sortedCursor).isNotBlank();
            assertThat(probe.page("T02-final", combined + "&cursor=" + sortedCursor, 200,
                    ordered.subList(50, 98), ids, sizeReferences)).isNull();

            reclassifyProduct(ids.get(97), category, other);
            unclassifyProduct(ids.get(96), category);
            var selected = new ArrayList<>(population);
            selected.remove(97);
            selected.remove(96);
            var selectedReferences = references(selected, null);
            var selective = new ArrayList<>(ids.subList(0, 99));
            selective.remove(97);
            selective.remove(96);
            String selectiveCriteria = criteria.replace("maxPrice=26", "maxPrice=25");
            String selectiveCursor = probe.page("T04-first", selectiveCriteria, 200, selective.subList(0, 50), ids, selectedReferences);
            assertThat(selectiveCursor).isNotBlank();
            assertThat(probe.page("T04-final", selectiveCriteria + "&cursor=" + selectiveCursor, 200,
                    selective.subList(50, selective.size()), ids, selectedReferences)).isNull();

            assertThatThrownBy(() -> jdbc.sql("""
                    INSERT INTO product.product_variant
                        (variant_id, product_id, family, attribute_standard_version, size_applicable,
                         colour_applicable, size_code, colour_code, fit, material)
                    SELECT 'category-dense-rejected-variant', product_id, family, attribute_standard_version,
                           size_applicable, colour_applicable, size_code, colour_code, fit, material
                    FROM product.product_variant WHERE variant_id = 'category-dense-001-variant-6'
                    """).update()).isInstanceOf(org.springframework.dao.DuplicateKeyException.class)
                    .hasMessageContaining("product_variant_configuration_unique");
            variantOverflow.set(true);
            probe.page("T06-variant-overflow", criteria, 503, List.of(), List.of(), List.of());
            variantOverflow.set(false);
            publishSearchFixture(publicationsToClean, maximumFootwearProduct("category-dense-101"));
            probe.page("T05-candidate-overflow", criteria, 503, List.of(), List.of(), List.of());
        } finally {
            cleanupFixture.removeWorkload();
            cleanupCategories();
        }
    }

    private static List<SearchBasePriceEvidence.Reference> references(List<Product> products, String suffix) {
        return products.stream().flatMap(product -> product.variants().stream()
                .filter(variant -> suffix == null || variant.id().value().endsWith(suffix))
                .map(variant -> new SearchBasePriceEvidence.Reference(product.id().value(), variant.id().value())))
                .toList();
    }

    private final class DenseCategoryProbe {
        private final SearchWorkload workload;
        private final AtomicInteger projected = new AtomicInteger();
        private final AtomicInteger categorySql = new AtomicInteger();
        private final AtomicLong deadline = new AtomicLong();
        private final AtomicLong throughEncoding = new AtomicLong();
        private final AtomicReference<Thread> worker = new AtomicReference<>();
        private final List<PricePhaseTiming> phases = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final List<List<String>> categorySubjects = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final List<SearchCategoryEvidence.Batch> categoryBatches = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final List<List<Subject>> priceSubjects = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final List<SearchBasePriceEvidence.Accounting> priceBatches = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final java.util.concurrent.Semaphore categoryPermits;

        DenseCategoryProbe(SearchWorkload workload) {
            this.workload = workload;
            var product = org.mockito.Mockito.mock(PostgresSearchableProductRead.class,
                    org.mockito.AdditionalAnswers.delegatesTo(workload.read()));
            org.mockito.Mockito.doAnswer(call -> {
                captureDeadline(call.getArgument(1, Long.class));
                var result = workload.read().observePriceSearch(call.getArgument(0), call.getArgument(1));
                assertOwnerReturned();
                result.ifPresent(snapshot -> projected.set(snapshot.products().stream()
                        .mapToInt(candidate -> candidate.variants().size()).sum()));
                return result;
            }).when(product).observePriceSearch(org.mockito.ArgumentMatchers.any(UUID.class),
                    org.mockito.ArgumentMatchers.anyLong());
            org.mockito.Mockito.doAnswer(call -> {
                captureDeadline(call.getArgument(2, Long.class));
                boolean result = workload.read().verifyPriceSearch(call.getArgument(0), call.getArgument(1), call.getArgument(2));
                assertOwnerReturned();
                return result;
            }).when(product).verifyPriceSearch(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.anyLong());

            var statements = new CategoryJdbcObservation(priceTestDataSource, sql -> sql, (sql, method) -> {
                if (method.getName().equals("executeQuery")) categorySql.incrementAndGet();
            });
            var store = new PostgresCategoryLifecycleStore(jdbc, statements);
            var reads = new TransactionTemplate(transactionManager);
            reads.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
            reads.setReadOnly(true);
            var categoryOperations = new CategoryLifecycleOperations(scope -> null, (id, expires) -> {
                throw new AssertionError("Search cannot request classification authority");
            }, store, reads, new TransactionTemplate(transactionManager));
            categoryPermits = categoryOperations.sharedAdmission();
            var category = new ObserveSearchCategoryEvidence(categoryPermits, request -> {
                assertThat(request.principal()).isEqualTo("search-category-evidence");
                assertThat(request.taxonomy()).isEqualTo("CONTROLLED");
                assertThat(request.action()).isEqualTo(CategoryLifecycleOperations.Action.OBSERVE_BATCH);
                assertThat(request.purpose()).isEqualTo("SEARCH_CATEGORY_FILTER");
                return request;
            }, store, reads);
            var pricing = new ObserveSearchBasePrices(basePrices, transactionManager);
            var search = new SearchStorefrontProducts(new ProductSearchSourceAdapter(product), (subjects, expires) -> {
                captureDeadline(expires);
                assertOwnerReturned();
                priceSubjects.add(subjects);
                var result = pricing.observe(subjects, expires);
                assertOwnerReturned();
                if (result instanceof SearchBasePriceEvidence.Batch batch) priceBatches.add(batch.accounting());
                return result;
            }, (id, subjects, expires) -> {
                captureDeadline(expires);
                assertOwnerReturned();
                categorySubjects.add(subjects);
                var result = category.observe(id, subjects, expires);
                assertOwnerReturned();
                if (result instanceof SearchCategoryEvidence.Batch batch) categoryBatches.add(batch);
                return result;
            }, (phase, elapsed) -> {
                phases.add(new PricePhaseTiming(phase, elapsed));
                if (phase == SearchStorefrontProducts.Phase.ENCODING) {
                    throughEncoding.set(System.nanoTime() - deadline.get() + TimeUnit.MILLISECONDS.toNanos(500));
                }
            });
            cleanupFixture.installCategorySearch(new StorefrontSearchController(search, json, cleanupFixture.telemetry));
        }

        private void captureDeadline(long expires) {
            worker.set(Thread.currentThread());
            long previous = deadline.compareAndExchange(0, expires);
            assertThat(previous == 0 || previous == expires).isTrue();
            assertThat(expires - System.nanoTime()).isBetween(1L, TimeUnit.MILLISECONDS.toNanos(500));
        }

        private void assertOwnerReturned() {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(TransactionSynchronizationManager.hasResource(priceTestDataSource)).isFalse();
        }

        String page(String label, String criteria, int status, List<String> expected,
                List<String> candidates, List<SearchBasePriceEvidence.Reference> requiredPrices) throws Exception {
            workload.windows().clear();
            workload.retrievedRows().set(0);
            org.mockito.Mockito.clearInvocations(workload.observed());
            projected.set(0);
            categorySql.set(0);
            deadline.set(0);
            throughEncoding.set(-1);
            worker.set(null);
            phases.clear();
            categorySubjects.clear();
            categoryBatches.clear();
            priceSubjects.clear();
            priceBatches.clear();

            long start = System.nanoTime();
            var response = priceRequest(criteria);
            long duration = System.nanoTime() - start;
            Thread execution = worker.get();
            boolean joined = execution != null && execution.join(Duration.ofSeconds(5));
            var body = response.getBody();
            List<String> returned = body.path("items").findValuesAsText("productId");
            String cursor = body.path("nextCursor").asText(null);
            var sequence = phases.stream().map(PricePhaseTiming::phase)
                    .filter(phase -> phase != SearchStorefrontProducts.Phase.MATCHING_SORTING).toList();
            System.out.printf("E2\texecution\t%s\t%d\t%d\t%d\t%d\t%s\t%d\t%d\t%d\t%d\t%d\t%s%n",
                    label, response.getStatusCode().value(), workload.windows().stream().mapToInt(Integer::intValue).sum(),
                    workload.retrievedRows().get(), projected.get(), workload.windows(), categoryBatches.size(),
                    categorySubjects.stream().mapToInt(List::size).sum(), categorySql.get(), priceBatches.size(),
                    priceSubjects.stream().mapToInt(List::size).sum(), joined ? "worker-terminated" : "unconfirmed");
            System.out.printf("E2\tpagination\t%s\t%s\t%s\t%s\t%s%n", label, csv(expected), csv(returned),
                    criteria.contains("&cursor=") ? criteria.substring(criteria.indexOf("&cursor=") + 8) : "-",
                    cursor == null ? "-" : cursor);
            System.out.printf("E2\tsequence\t%s\t%s%n", label, sequence);
            for (int index = 0; index < categorySubjects.size(); index++) {
                System.out.printf("E2\tcategory\t%s\t%d\t%s\t%s%n", label, index + 1, csv(categorySubjects.get(index)),
                        index < categoryBatches.size() ? categoryBatches.get(index).navigation() : "unavailable");
            }
            for (int index = 0; index < priceSubjects.size(); index++) {
                System.out.printf("E2\tpricing\t%s\t%d\t%s\t%s%n", label, index + 1,
                        csv(priceSubjects.get(index).stream().map(subject -> subject.productReference()
                                + "/" + subject.variantReference()).toList()),
                        index < priceBatches.size() ? priceBatches.get(index) : "unavailable");
            }
            for (var timing : phases) {
                System.out.printf("E2\tdeadline\t%s\t%d\t%d\t%d\t%s\t%d\t%s%n", label, deadline.get(),
                        duration, throughEncoding.get(), timing.phase(), timing.elapsed(), joined);
            }
            assertThat(joined).isTrue();
            assertThat(response.getStatusCode().value()).as(label).isEqualTo(status);
            assertThat(categoryPermits.availablePermits()).isEqualTo(2);
            org.mockito.Mockito.verify(workload.observed(), org.mockito.Mockito.never()).load(org.mockito.ArgumentMatchers.any());
            org.mockito.Mockito.verify(workload.observed(), org.mockito.Mockito.never()).loadAll(org.mockito.ArgumentMatchers.anyList());
            if (status == 503) {
                assertUnavailableWithoutItems(response);
                assertThat(workload.windows()).containsExactly(25, 25, 25, label.startsWith("T05") ? 26 : 25);
                assertThat(workload.retrievedRows().get()).isEqualTo(label.startsWith("T05") ? 0 : 2101);
                assertThat(projected).hasValue(0);
                assertThat(categorySubjects).isEmpty();
                assertThat(priceSubjects).isEmpty();
                assertThat(categorySql).hasValue(0);
                return null;
            }
            assertThat(workload.windows()).containsExactly(25, 25, 25, 25);
            assertThat(workload.retrievedRows()).hasValue(2100);
            assertThat(projected).hasValue(2100);
            assertThat(categorySubjects).containsExactly(candidates, candidates);
            assertThat(candidates).doesNotHaveDuplicates().hasSize(100);
            assertThat(categoryBatches).hasSize(2);
            assertThat(categoryBatches.getFirst()).isEqualTo(categoryBatches.getLast());
            assertThat(categoryBatches.getFirst().navigation().state()).isEqualTo(SearchCategoryEvidence.NavigationState.ENABLED);
            assertThat(categoryBatches.getFirst().memberships()).extracting(SearchCategoryEvidence.MembershipEvidence::productId)
                    .containsExactlyElementsOf(candidates);
            assertThat(categorySql).hasValue(2);
            if (status == 409) {
                assertThat(body.path("code").asText()).isEqualTo("SEARCH_RESTART_REQUIRED");
                assertThat(body.has("items") || body.has("nextCursor")).isFalse();
                assertThat(priceSubjects).isEmpty();
                return null;
            }
            var required = requiredPrices.stream()
                    .map(reference -> new Subject(reference.productReference(), reference.variantReference()))
                    .toList();
            assertThat(required).doesNotHaveDuplicates();
            assertThat(priceSubjects).hasSize(2);
            assertThat(priceSubjects.getFirst()).containsExactlyInAnyOrderElementsOf(required);
            assertThat(priceSubjects.getLast()).containsExactlyElementsOf(priceSubjects.getFirst());
            assertThat(priceBatches).hasSize(2).allSatisfy(batch -> {
                assertThat(batch.subjectObservations()).isEqualTo(required.size());
                assertThat(batch.resultRows()).isEqualTo(required.size());
                assertThat(batch.matchedRows()).isEqualTo(required.size() * 3);
                assertThat(batch.projectedBytes()).isBetween(1, required.size() * 1024);
            });
            assertThat(priceSubjects.stream().mapToInt(List::size).sum()).isLessThanOrEqualTo(4200);
            assertThat(sequence).containsExactly(SearchStorefrontProducts.Phase.CURSOR,
                    SearchStorefrontProducts.Phase.PRODUCT_A,
                    SearchStorefrontProducts.Phase.CATEGORY_PRE, SearchStorefrontProducts.Phase.PRICING_B,
                    SearchStorefrontProducts.Phase.PRODUCT_C, SearchStorefrontProducts.Phase.CATEGORY_POST,
                    SearchStorefrontProducts.Phase.PRICING_D, SearchStorefrontProducts.Phase.CURSOR,
                    SearchStorefrontProducts.Phase.ENCODING);
            assertThat(throughEncoding.get()).isBetween(0L, TimeUnit.MILLISECONDS.toNanos(500));
            assertThat(returned).containsExactlyElementsOf(expected).doesNotHaveDuplicates();
            return cursor;
        }

        private String csv(List<String> values) {
            return String.join(",", values);
        }
    }

    private void seedDensePrices(List<Product> population,
            java.util.function.ToIntBiFunction<Product, ProductVariant> price) {
        var subjects = new java.util.ArrayList<Object[]>();
        var heads = new java.util.ArrayList<Object[]>();
        var audits = new java.util.ArrayList<Object[]>();
        for (var product : population) {
            for (var variant : product.variants()) {
                var operation = UUID.randomUUID();
                subjects.add(new Object[]{variant.id().value(), product.id().value(), operation.toString()});
                heads.add(new Object[]{variant.id().value(), product.id().value(), operation.toString(),
                        price.applyAsInt(product, variant)});
                audits.add(new Object[]{operation, product.id().value(), variant.id().value(), operation.toString(),
                        UUID.randomUUID()});
            }
        }
        assertThat(subjects).hasSize(2100);
        // Seed controlled evidence in one transaction using the actual Pricing integrity constraints.
        var pricingJdbc = new org.springframework.jdbc.core.JdbcTemplate(priceTestDataSource);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            pricingJdbc.batchUpdate("INSERT INTO pricing.base_price_subject VALUES (?,?,?)", subjects);
            pricingJdbc.batchUpdate("""
                    INSERT INTO pricing.base_price_revision
                        (variant_reference,product_reference,revision,previous_revision,kind,amount,currency)
                    VALUES (?,?,?,null,'ASSIGN',?,'ZAR')
                    """, heads);
            pricingJdbc.batchUpdate("""
                    INSERT INTO pricing.base_price_operation_audit
                        (operation_id,product_reference,variant_reference,action,revision,actor,
                         independent_approval_required,product_lifecycle,product_revision,correlation,
                         decision_reference,assignment_reference,assurance_reference)
                    VALUES (?,?,?,'INITIALIZE',?,?,false,'DRAFT','test-revision','price-density',
                            'test-decision','test-assignment','test-assurance')
                    """, audits);
        });
    }

    private org.springframework.http.ResponseEntity<JsonNode> measuredPricePage(String label, String criteria,
            int first, int population, SearchWorkload workload, AtomicInteger projected,
            List<SearchBasePriceEvidence.Accounting> counts, AtomicReference<Thread> worker,
            java.util.concurrent.atomic.AtomicLong requestDeadline,
            java.util.concurrent.atomic.AtomicLong serverThroughEncoding,
            java.util.Queue<PricePhaseTiming> measuredPhases) throws Exception {
        // Reset per-request counters
        workload.windows().clear();
        workload.retrievedRows().set(0);
        org.mockito.Mockito.clearInvocations(workload.observed());
        projected.set(0);
        counts.clear();
        worker.set(null);
        requestDeadline.set(0);
        serverThroughEncoding.set(-1);
        measuredPhases.clear();

        long httpStart = System.nanoTime();
        var response = priceRequest(criteria);
        long httpDuration = System.nanoTime() - httpStart;

        var execution = worker.get();
        boolean workerJoined = execution != null && execution.join(Duration.ofSeconds(5));
        for (var timing : measuredPhases) {
            System.out.printf("PRICE phase %s %d ns%n", timing.phase(), timing.elapsed());
        }
        System.out.printf("PRICE server %s throughEncodingNs=%d%n", label, serverThroughEncoding.get());
        if (response.getStatusCode().value() == 200) {
            assertThat(serverThroughEncoding.get()).isBetween(0L, TimeUnit.MILLISECONDS.toNanos(500));
        }

        var windows = workload.windows();
        var expected = List.of(25, 25, 25, population - 75);

        // Verify worker completed and cleanup confirmed
        if (population == 100) {
            assertThat(workerJoined).as("Worker must complete for population 100").isTrue();
        }

        // Verify workload constraints
        assertThat(windows).containsExactlyElementsOf(expected.subList(0, windows.size()));
        assertThat(workload.retrievedRows().get()).isBetween(0, 2200);
        assertThat(projected.get()).isBetween(0, 2100);

        // Verify no unauthorized aggregate reloads
        org.mockito.Mockito.verify(workload.observed(), org.mockito.Mockito.never())
                .load(org.mockito.ArgumentMatchers.any(ProductId.class));
        org.mockito.Mockito.verify(workload.observed(), org.mockito.Mockito.never())
                .loadAll(org.mockito.ArgumentMatchers.anyList());
        org.mockito.Mockito.verify(workload.observed(), org.mockito.Mockito.atMostOnce())
                .loadAllForFilteredSearch(org.mockito.ArgumentMatchers.anyList());

        // Verify per-batch accounting when batches present
        assertThat(counts).allSatisfy(accounting -> {
            assertThat(accounting.subjectObservations()).isEqualTo(2100);
            assertThat(accounting.resultRows()).isEqualTo(2100);
            assertThat(accounting.matchedRows()).isEqualTo(6300);
            assertThat(accounting.projectedBytes()).isBetween(1, 2100 * 1024);
        });

        // For population 100, verify complete workload
        if (population == 100 && response.getStatusCode().value() == 200) {
            assertThat(windows).containsExactlyElementsOf(expected);
            assertThat(workload.retrievedRows().get()).isEqualTo(2100);
            assertThat(projected.get()).isEqualTo(2100);
            assertThat(counts).hasSize(2);
        }

        // Output detailed measurements
        System.out.printf("PRICE sample %s http=%d httpDurationNs=%d windows=%s retrieved=%d projected=%d " +
                        "batches=%d pricing=%s workerJoined=%s%n",
                label, response.getStatusCode().value(), httpDuration, windows,
                workload.retrievedRows().get(), projected.get(), counts.size(), counts, workerJoined);

        String inputCursor = criteria.contains("&cursor=") ? criteria.substring(criteria.indexOf("&cursor=") + 8) : "-";
        String outputCursor = response.getBody().path("nextCursor").asText("-");
        var returned = response.getBody().path("items").findValuesAsText("productId");
        var expectedIds = population == 100 ? java.util.stream.IntStream.range(first, first + 50)
                .mapToObj(index -> "price-dense-%03d".formatted(index)).toList() : List.<String>of();
        System.out.printf("PRICE evidence\t%s\t%d\t%d\t%d\t%d\t%s\t%d\t%d\t%d\t%s\t%s\t%s\t%s%n",
                label, response.getStatusCode().value(), windows.stream().mapToInt(Integer::intValue).sum(),
                workload.retrievedRows().get(), projected.get(), windows, counts.size(),
                counts.stream().mapToInt(SearchBasePriceEvidence.Accounting::subjectObservations).sum(),
                serverThroughEncoding.get(), workerJoined, String.join(",", expectedIds), String.join(",", returned),
                inputCursor + " -> " + outputCursor);
        return response;
    }

    private void installPrice(Runnable afterFirstPricingCommit, AtomicInteger observations) {
        var owner = new ObserveSearchBasePrices(basePrices, transactionManager);
        cleanupFixture.installPrice((subjects, deadline) -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            SearchBasePriceEvidence.Result result = owner.observe(subjects, deadline);
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            observations.incrementAndGet();
            afterFirstPricingCommit.run();
            if (result instanceof SearchBasePriceEvidence.Batch batch) {
                System.out.printf("PRICE workload %s%n", batch.accounting());
            }
            return result;
        }, (phase, elapsed) -> System.out.printf("PRICE phase %s %d ns%n", phase, elapsed), json);
    }

    private void assignSearchPrice(Product product, ProductSize size, String amount) {
        var variant = product.variants().stream().filter(v -> size.equals(v.configuration().size()))
                .findFirst().orElseThrow();
        commercial.price(product.id(), variant.id(), BasePriceAuthorizationPort.Action.INITIALIZE, null, amount);
    }

    private void assignSearchPrice(Product product, int index, String amount) {
        commercial.price(product.id(), product.variants().get(index).id(), BasePriceAuthorizationPort.Action.INITIALIZE,
                null, amount);
    }

    private org.springframework.http.ResponseEntity<JsonNode> priceRequest(String criteria) {
        long start = System.nanoTime();
        var response = http.getForEntity(StorefrontSearchController.PATH + "?" + criteria + "&currency=ZAR", JsonNode.class);
        System.out.printf("PRICE HTTP %d %d ns%n", response.getStatusCode().value(), System.nanoTime() - start);
        return response;
    }

    @Test
    void witnessMigratesCleanlyAndUpgradesExistingV29() {
        assertThat(witness()).satisfies(value -> {
            assertThat(value.incarnation()).isNotEqualTo(new UUID(0, 0));
            assertThat(value.generation()).isNotNegative();
        });
        assertThat(jdbc.sql("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1")
                .query(String.class).single()).isEqualTo("31");

        jdbc.sql("CREATE DATABASE price_witness_v29_upgrade").update();
        var source = new org.springframework.jdbc.datasource.DriverManagerDataSource(POSTGRESQL.getJdbcUrl()
                .replace("/" + POSTGRESQL.getDatabaseName(), "/price_witness_v29_upgrade"),
                POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
        org.flywaydb.core.Flyway.configure().dataSource(source).target("29").load().migrate();
        var upgrade = org.flywaydb.core.Flyway.configure().dataSource(source).target("29.1").load();
        assertThat(upgrade.migrate().migrationsExecuted).isOne();
        assertThat(upgrade.info().current().getVersion().getVersion()).isEqualTo("29.1");
        upgrade.validate();
        var upgraded = JdbcClient.create(source);
        assertThat(readWitness(upgraded).generation()).isZero();
        assertThat(readWitness(upgraded).incarnation()).isNotEqualTo(witness().incarnation());
    }

    @Test
    void draftRepresentationVariantsMediaAndBindingAdvanceCoverage() throws Exception {
        var draft = new Product(new ProductId("price-coverage-draft-" + UUID.randomUUID()),
                ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, true, true);
        long initial = witness().generation();
        products.create(draft);
        assertThat(witness().generation()).isEqualTo(initial + 1);

        var product = fixture("price-coverage-media", false, true);
        assertThat(witness().generation()).isGreaterThan(initial + 1);
        var first = product.variants().getFirst();
        var changed = new ProductVariant(first.id(), product.id(),
                new VariantConfiguration(ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, true, true,
                        ProductSize.apparel("S"), new ProductColour("BLACK")), null, null);
        var added = new ProductVariant(new ProductVariantId("coverage-" + UUID.randomUUID()), product.id(),
                new VariantConfiguration(ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, true, true,
                        ProductSize.apparel("XL"), new ProductColour("BLACK")), null, null);

        long beforeUpdate = witness().generation();
        updates.update(new UpdateDraftProduct.Command(product.id(), product.revision(),
                new ProductContent("New Coat", "New description"),
                List.of(changed, product.variants().getLast(), added), product.media()));
        assertThat(witness().generation()).isGreaterThan(beforeUpdate);
        var updated = products.load(product.id()).orElseThrow();
        assertThat(updated.variants()).extracting(ProductVariant::id).containsExactlyInAnyOrder(
                changed.id(), product.variants().getLast().id(), added.id());
        assertThat(updated.content().name()).isEqualTo("New Coat");

        long beforeDeniedRemoval = witness().generation();
        assertThatThrownBy(() -> updates.update(new UpdateDraftProduct.Command(product.id(), updated.revision(),
                updated.content(), List.of(changed), updated.media()))).isInstanceOf(UpdateDraftProduct.Rejected.class);
        assertThat(witness().generation()).isEqualTo(beforeDeniedRemoval);

        // No application command authorizes removal. Exercise the direct table guard in a
        // reversible transaction so no inconsistent aggregate is left behind.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(jdbc.sql("DELETE FROM product.product_variant WHERE variant_id = :id")
                    .param("id", added.id().value()).update()).isOne();
            assertThat(witness().generation()).isEqualTo(beforeDeniedRemoval + 1);
            status.setRollbackOnly();
        });
        assertThat(witness().generation()).isEqualTo(beforeDeniedRemoval);
    }

    @Test
    void bindingAndTriggeredUnpublicationAdvanceIndependentCoverage() throws Exception {
        var product = fixture("price-coverage-binding", false);
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 3, BufferedImage.TYPE_INT_ARGB), "png", output);
        var asset = ingestion.ingest(product.id(), output.toByteArray());
        var image = new ProductMedia("coverage-image-" + UUID.randomUUID(), product.id(), null,
                asset.assetRevision(), "https://media.example/coverage.png", "Cover");
        var beforeMedia = witness();
        updates.update(new UpdateDraftProduct.Command(product.id(), product.revision(), product.content(),
                product.variants(), List.of(image)));
        var updated = products.load(product.id()).orElseThrow();
        assertThat(witness().generation()).isGreaterThan(beforeMedia.generation());
        assertThat(updated.media()).containsExactly(image);
        var beforeBinding = witness();
        bindings.bind(new BindProductImageAssociation.Command(updated.id(), updated.revision(), image.id(),
                updated.revision(), asset.assetId(), asset.assetRevision(), asset.sha256(), null));
        assertThat(witness().generation()).isEqualTo(beforeBinding.generation() + 1);
        authority.subjects.put(updated.id(), List.of(new MediaSubject(image.id(), asset.assetId().toString(),
                asset.assetRevision(), updated.revision(), null)));

        var acceptance = publishSearchFixture(publicationsToClean, updated);
        var source = new PostgresSearchableProductRead(operations, jdbc);
        var request = UUID.randomUUID();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        var observed = source.observePriceSearch(request, deadline).orElseThrow();
        var beforeUnpublish = witness();
        var unpublish = command(updated);
        authority.grant(unpublish, Action.UNPUBLISH, acceptance.operation());
        assertThat(operations.unpublish(unpublish, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
        publicationsToClean.remove(updated);
        assertThat(witness().generation()).isGreaterThanOrEqualTo(beforeUnpublish.generation() + 2);
        var current = products.load(updated.id()).orElseThrow();
        assertThat(current.lifecycle()).isEqualTo(ProductLifecycle.DRAFT);
        assertThat(current.revision()).isEqualTo(updated.revision());
        assertThat(source.verifyPriceSearch(observed, request, deadline)).isFalse();
    }

    @Test
    void priceObservationBindsExactVariantsAndRejectsSameRevisionWithdrawalAndNewCandidate() throws Exception {
        var product = fixture("price-coverage-first", true, true);
        var source = new PostgresSearchableProductRead(operations, jdbc);
        var request = UUID.randomUUID();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        long originalGeneration = witness().generation();
        var acceptance = accept(product);
        long acceptedGeneration = witness().generation();
        assertThat(acceptedGeneration).isGreaterThan(originalGeneration);
        var publication = command(product);
        authority.grant(publication, Action.PUBLISH, acceptance.operation());
        assertThat(operations.publish(publication, acceptance.operation())).isEqualTo(Mutation.COMMITTED);
        publicationsToClean.put(product, acceptance.operation());
        assertThat(witness().generation()).isGreaterThan(acceptedGeneration);
        assertThat(products.load(product.id()).orElseThrow().revision()).isEqualTo(product.revision());

        var before = source.observePriceSearch(request, deadline).orElseThrow();
        assertThat(before.products()).singleElement().satisfies(item ->
                assertThat(item.variants()).extracting(ReadSearchableProducts.VariantAttributes::variantId)
                        .containsExactlyInAnyOrderElementsOf(product.variants().stream().map(v -> v.id().value()).toList()));
        assertThat(source.verifyPriceSearch(before, request, deadline)).isTrue();
        assertThat(source.verifyPriceSearch(before, UUID.randomUUID(), deadline)).isFalse();
        assertThat(source.verifyPriceSearch(before, request, deadline + 1)).isFalse();

        withdrawSupportingBinding(product, product.media().getFirst());
        assertThat(products.load(product.id()).orElseThrow().revision()).isEqualTo(product.revision());
        assertThat(source.verifyPriceSearch(before, request, deadline)).isFalse();
        var withdrawn = source.observePriceSearch(request, deadline).orElseThrow();
        assertThat(withdrawn.products()).isEmpty();

        var newCandidate = fixture("price-coverage-new", false);
        publishSearchFixture(publicationsToClean, newCandidate);
        assertThat(source.verifyPriceSearch(withdrawn, request, deadline)).isFalse();
        assertThat(source.observePriceSearch(request, deadline).orElseThrow().products())
                .extracting(ReadSearchableProducts.ProductDescription::productId).containsExactly(newCandidate.id().value());
        var priceDisabled = http.getForEntity(StorefrontSearchController.PATH + "?minPrice=0&currency=ZAR", JsonNode.class);
        assertThat(priceDisabled.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void witnessAdvancementRollsBackAndCommittedChangeBackRejectsOriginalObservation() {
        var product = new Product(new ProductId("price-coverage-rollback-" + UUID.randomUUID()),
                ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, false, false);
        products.create(product);
        var source = new PostgresSearchableProductRead(operations, jdbc);
        var request = UUID.randomUUID();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        var observed = source.observePriceSearch(request, deadline).orElseThrow();
        var before = witness();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            setLifecycle(product, "ARCHIVED");
            assertThat(witness().generation()).isEqualTo(before.generation() + 1);
            status.setRollbackOnly();
        });
        assertThat(witness()).isEqualTo(before);
        assertThat(products.load(product.id()).orElseThrow().lifecycle()).isEqualTo(ProductLifecycle.DRAFT);
        assertThat(source.verifyPriceSearch(observed, request, deadline)).isTrue();
        setLifecycle(product, "ARCHIVED");
        setLifecycle(product, "DRAFT");
        assertThat(witness().generation()).isEqualTo(before.generation() + 2);
        assertThat(products.load(product.id()).orElseThrow().revision()).isEqualTo(product.revision());
        assertThat(source.verifyPriceSearch(observed, request, deadline)).isFalse();
    }

    @Test
    void variantMutationInvalidatesObservationWithoutAdmittingTheDraft() throws Exception {
        var draft = fixture("price-coverage-variant-currentness", false, true);
        var source = new PostgresSearchableProductRead(operations, jdbc);
        var request = UUID.randomUUID();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        var before = source.observePriceSearch(request, deadline).orElseThrow();
        assertThat(before.products()).isEmpty();
        var extra = new ProductVariant(new ProductVariantId("coverage-" + UUID.randomUUID()), draft.id(),
                new VariantConfiguration(ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, true, true,
                        ProductSize.apparel("XL"), new ProductColour("BLACK")), null, null);
        var extended = new java.util.ArrayList<>(draft.variants());
        extended.add(extra);
        updates.update(new UpdateDraftProduct.Command(draft.id(), draft.revision(),
                draft.content(), extended, draft.media()));
        assertThat(source.verifyPriceSearch(before, request, deadline)).isFalse();
        assertThat(source.observePriceSearch(request, deadline).orElseThrow().products()).isEmpty();
        assertThat(products.load(draft.id()).orElseThrow().variants())
                .extracting(ProductVariant::id).contains(extra.id());
    }

    @Test
    void witnessSerializesDistinctAndSameProductWritersBeforeProductLocks() throws Exception {
        var first = new Product(new ProductId("price-coverage-writer-first-" + UUID.randomUUID()),
                ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, false, false);
        var second = new Product(new ProductId("price-coverage-writer-second-" + UUID.randomUUID()),
                ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, false, false);
        products.create(first);
        products.create(second);
        for (boolean sameProduct : List.of(false, true)) {
            Product target = sameProduct ? first : second;
            long initial = witness().generation();
            var release = new CountDownLatch(1);
            var firstPid = new java.util.concurrent.CompletableFuture<Integer>();
            var secondPid = new java.util.concurrent.CompletableFuture<Integer>();
            long start = System.nanoTime();
            try (var workers = Executors.newFixedThreadPool(2)) {
                var owner = workers.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    setLifecycle(first, "ARCHIVED");
                    firstPid.complete(coverageBackendPid());
                    await(release);
                }));
                try {
                    int blocker = firstPid.get(5, TimeUnit.SECONDS);
                    var contender = workers.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                        secondPid.complete(coverageBackendPid());
                        setLifecycle(target, "DRAFT");
                    }));
                    int waiting = secondPid.get(5, TimeUnit.SECONDS);
                    long detectionDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    boolean blocked;
                    do {
                        blocked = jdbc.sql("SELECT :blocker = ANY (pg_blocking_pids(:waiting))")
                                .param("blocker", blocker).param("waiting", waiting).query(Boolean.class).single();
                    } while (!blocked && System.nanoTime() < detectionDeadline);
                    assertThat(blocked).isTrue();
                    if (!sameProduct) {
                        // The waiting writer has not locked its independently owned target row.
                        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                                jdbc.sql("SELECT 1 FROM product.product WHERE product_id=:id FOR UPDATE NOWAIT")
                                    .param("id", target.id().value()).query(Integer.class).single());
                    }
                    release.countDown();
                    owner.get(5, TimeUnit.SECONDS);
                    contender.get(5, TimeUnit.SECONDS);
                } finally {
                    release.countDown();
                }
            }
            var finalWitness = witness();
            assertThat(finalWitness.generation()).isEqualTo(initial + 2);
            System.out.printf("PRICE-02A contention sameProduct=%s writers=2 committed=2 rejected=0 lost=0 "
                    + "deadlocks=0 waitObserved=true elapsedMillis=%d finalGeneration=%d%n", sameProduct,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), finalWitness.generation());
        }
    }

    @Test
    void coverageLockHonorsShorterCallerTimeoutAndRestoresTheSetting() throws Exception {
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var before = witness();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var holder = executor.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                jdbc.sql("SET LOCAL lock_timeout='2s'").update();
                productStore.lockSearchCoverageWitness();
                assertThat(jdbc.sql("SHOW lock_timeout").query(String.class).single()).isEqualTo("2s");
                held.countDown();
                await(release);
            }));
            try {
                await(held);
                assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    jdbc.sql("SET LOCAL lock_timeout='40ms'").update();
                    productStore.lockSearchCoverageWitness();
                })).isInstanceOfSatisfying(DataAccessException.class, failure ->
                        assertThat(failure.getMostSpecificCause()).isInstanceOfSatisfying(
                                java.sql.SQLException.class, cause -> assertThat(cause.getSQLState()).isEqualTo("55P03")));
            } finally {
                release.countDown();
            }
            holder.get(5, TimeUnit.SECONDS);
        }
        assertThat(witness()).isEqualTo(before);
    }

    @Test
    void priceWitnessRejectsMissingExhaustedAndReplacedIdentity() {
        var source = new PostgresSearchableProductRead(operations, jdbc);
        var request = UUID.randomUUID();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        var original = witness();
        var observation = source.observePriceSearch(request, deadline).orElseThrow();
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM product.search_coverage_witness").update())
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.sql("UPDATE product.search_coverage_witness SET generation=-1").update())
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> replaceWitnessForFailureQualification(new CoverageState(new UUID(0, 0), 0)))
                .isInstanceOf(DataAccessException.class);
        assertThat(witness()).isEqualTo(original);
        try {
            replaceWitnessForFailureQualification(null);
            assertThat(source.observePriceSearch(request, deadline)).isEmpty();
            assertThat(source.verifyPriceSearch(observation, request, deadline)).isFalse();
            assertThatThrownBy(() -> jdbc.sql("SELECT product.lock_search_coverage_witness()").query().singleRow())
                    .isInstanceOf(DataAccessException.class);

            replaceWitnessForFailureQualification(new CoverageState(original.incarnation(), Long.MAX_VALUE));
            assertThat(source.observePriceSearch(request, deadline)).isEmpty();
            assertThat(source.verifyPriceSearch(observation, request, deadline)).isFalse();
            var denied = new Product(new ProductId("price-exhausted-" + UUID.randomUUID()),
                    ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, false, false);
            assertThatThrownBy(() -> products.create(denied)).isInstanceOf(DataAccessException.class);
            assertThat(products.load(denied.id())).isEmpty();

            replaceWitnessForFailureQualification(new CoverageState(UUID.randomUUID(), original.generation()));
            assertThat(source.verifyPriceSearch(observation, request, deadline)).isFalse();
            assertThat(source.observePriceSearch(request, deadline)).isPresent();
        } finally {
            replaceWitnessForFailureQualification(original);
        }
    }

    @Test
    void pricePhaseAUsesOneSnapshotAndPhaseCDoesNotRetraverse() throws Exception {
        var product = fixture("price-coverage-snapshot", false);
        publishSearchFixture(publicationsToClean, product);
        var newCandidate = fixture("price-coverage-bracket", false);
        var snapshotEstablished = new CountDownLatch(1);
        var finishTraversal = new CountDownLatch(1);
        var measuredJdbc = org.mockito.Mockito.mock(JdbcClient.class, org.mockito.AdditionalAnswers.delegatesTo(jdbc));
        var authoritativeStore = new com.enterprise.fashion.ecommerce.product.adapter.out.persistence.PostgresProductPersistenceAdapter(
                aggregateTemplate, measuredJdbc);
        var measured = org.mockito.Mockito.mock(ProductPersistencePort.class,
                org.mockito.AdditionalAnswers.delegatesTo(authoritativeStore));
        org.mockito.Mockito.doAnswer(call -> {
            snapshotEstablished.countDown();
            await(finishTraversal);
            return productStore.findCatalogueCandidateIdsAfter(call.getArgument(0), call.getArgument(1));
        }).when(measured).findCatalogueCandidateIdsAfter(org.mockito.ArgumentMatchers.nullable(ProductId.class),
                org.mockito.ArgumentMatchers.anyInt());
        var source = new PostgresSearchableProductRead(
                composition(measured, jdbc, json, authority, transaction(transactionManager)), measuredJdbc);
        var request = UUID.randomUUID();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var first = worker.submit(() -> source.observePriceSearch(request, deadline));
            try {
                await(snapshotEstablished);
                publishSearchFixture(publicationsToClean, newCandidate);
            } finally {
                finishTraversal.countDown();
            }
            var result = first.get(5, TimeUnit.SECONDS).orElseThrow();
            assertThat(result.products()).extracting(ReadSearchableProducts.ProductDescription::productId)
                    .containsExactly(product.id().value());
            org.mockito.Mockito.clearInvocations(measured);
            assertThat(source.verifyPriceSearch(result, request, deadline)).isFalse();
            org.mockito.Mockito.verify(measured).readSearchCoverageWitness();
            org.mockito.Mockito.verifyNoMoreInteractions(measured);
            org.mockito.Mockito.verify(measuredJdbc, org.mockito.Mockito.times(2))
                    .sql(org.mockito.ArgumentMatchers.contains("FROM product.search_coverage_witness"));
        }
    }

    @Test
    void priceWitnessCannotBeSubstitutedBySearchFacingCaller() {
        assertThat(java.util.Arrays.stream(ProductPublicationOperations.class.getMethods())
                .filter(method -> List.of("observePriceSearch", "verifyPriceSearch").contains(method.getName()))
                .flatMap(method -> java.util.Arrays.stream(method.getParameterTypes())))
                .doesNotContain(java.util.function.Supplier.class);
        var source = new PostgresSearchableProductRead(operations, jdbc);
        UUID request = UUID.randomUUID();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        var observation = source.observePriceSearch(request, deadline).orElseThrow();
        var original = witness();
        var proposedSearchJdbc = org.mockito.Mockito.mock(JdbcClient.class, org.mockito.AdditionalAnswers.delegatesTo(jdbc));
        org.mockito.Mockito.doThrow(new AssertionError("Search-facing adapter must not supply coverage evidence"))
                .when(proposedSearchJdbc).sql(org.mockito.ArgumentMatchers.contains("FROM product.search_coverage_witness"));
        var otherAdapter = new PostgresSearchableProductRead(operations, proposedSearchJdbc);
        var unrelatedOwner = new PostgresSearchableProductRead(
                composition(productStore, jdbc, json, authority, transaction(transactionManager)), jdbc);
        assertThat(unrelatedOwner.verifyPriceSearch(observation, request, deadline)).isFalse();
        try {
            replaceWitnessForFailureQualification(null);
            assertThat(otherAdapter.observePriceSearch(request, deadline)).isEmpty();
            assertThat(otherAdapter.verifyPriceSearch(observation, request, deadline)).isFalse();
        } finally {
            replaceWitnessForFailureQualification(original);
        }
    }

    private record CoverageState(UUID incarnation, long generation) { }

    private static CoverageState readWitness(JdbcClient client) {
        return client.sql("SELECT incarnation,generation FROM product.search_coverage_witness")
                .query((row, number) -> new CoverageState(row.getObject(1, UUID.class), row.getLong(2))).single();
    }

    private CoverageState witness() { return readWitness(jdbc); }

    private int coverageBackendPid() { return jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single(); }

    private void setLifecycle(Product product, String state) {
        assertThat(jdbc.sql("UPDATE product.product SET lifecycle=:state WHERE product_id=:id")
                .param("state", state).param("id", product.id().value()).update()).isOne();
    }

    private void replaceWitnessForFailureQualification(CoverageState state) {
        // Simulate privileged restore or loss in this disposable test database only.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.sql("ALTER TABLE product.search_coverage_witness DISABLE TRIGGER protect_search_coverage_rows").update();
            jdbc.sql("DELETE FROM product.search_coverage_witness").update();
            if (state != null) {
                jdbc.sql("INSERT INTO product.search_coverage_witness VALUES (TRUE,:incarnation,:generation)")
                        .param("incarnation", state.incarnation()).param("generation", state.generation()).update();
            }
            jdbc.sql("ALTER TABLE product.search_coverage_witness ENABLE TRIGGER protect_search_coverage_rows").update();
        });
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
        cursorBytes[0] = 4;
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
    void reconstructsPublishedVariantDescriptionsForPriceAndPriceFreeSearch() throws Exception {
        var fit = publishedDescriptiveVariant("fit", "Tailored", null);
        var material = publishedDescriptiveVariant("material", null, "Cotton");
        var both = publishedDescriptiveVariant("both", "Regular", "Linen");
        var nullable = publishedDescriptiveVariant("nullable", null, null);
        var expected = List.of(both, fit, material, nullable);
        for (var product : expected) assignSearchPrice(product, 0, "25");
        var ids = expected.stream().map(Product::id).toList();
        var actual = transaction(transactionManager).execute(status -> productStore.loadAllForFilteredSearch(ids))
                .orElseThrow();
        assertThat(actual).hasSize(expected.size());
        for (int index = 0; index < expected.size(); index++) {
            var original = expected.get(index);
            var reconstructed = actual.get(index);
            assertThat(reconstructed.revision()).isEqualTo(original.revision());
            var row = reconstructed.variants().getFirst();
            assertThat(row.id()).isEqualTo(original.variants().getFirst().id());
            assertThat(row.fit()).isEqualTo(original.variants().getFirst().fit());
            assertThat(row.material()).isEqualTo(original.variants().getFirst().material());
        }
        assertThat(operations.authorizeVisibility(actual)).allSatisfy(visibility ->
                assertThat(visibility.outcome()).isEqualTo(ProductVisibilityReadiness.VISIBLE));
        installPrice(() -> { }, new AtomicInteger());
        try {
            var expectedIds = ids.stream().map(ProductId::value).toList();
            var filtered = http.getForEntity(StorefrontSearchController.PATH + "?q=revisionfixture&size=Apparel:M",
                    JsonNode.class);
            assertThat(searchIds(filtered)).containsExactlyElementsOf(expectedIds);
            assertThat(searchIds(priceRequest("minPrice=25&maxPrice=25"))).containsExactlyElementsOf(expectedIds);
            var combined = priceRequest("q=revisionfixture&size=Apparel:M&colour=BLACK&minPrice=25");
            assertThat(searchIds(combined)).containsExactlyElementsOf(expectedIds);
            for (var item : combined.getBody().path("items")) {
                assertThat(item.properties()).extracting(Map.Entry::getKey)
                        .containsExactlyInAnyOrder("productId", "name");
            }
            var id = both.variants().getFirst().id().value();
            assertThat(jdbc.sql("UPDATE product.product_variant SET fit='Fixture mismatch' WHERE variant_id=:id")
                    .param("id", id).update()).isOne();
            try {
                assertUnavailableWithoutItems(priceRequest("minPrice=25"));
            } finally {
                assertThat(jdbc.sql("UPDATE product.product_variant SET fit='Regular' WHERE variant_id=:id")
                        .param("id", id).update()).isOne();
            }
        } finally {
            cleanupFixture.removeWorkload();
        }
    }

    private Product publishedDescriptiveVariant(String label, String fit, String material) throws Exception {
        var id = new ProductId("variant-closure-" + label + "-" + UUID.randomUUID());
        var draft = new Product(id, ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, true, true);
        products.create(draft);
        var buffer = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "png", buffer);
        var asset = ingestion.ingest(id, buffer.toByteArray());
        var image = new ProductMedia("hero-" + UUID.randomUUID(), id, null,
                asset.assetRevision(), "https://media.example/variant-closure.png", "Coat");
        var variant = new ProductVariant(new ProductVariantId("variant-" + UUID.randomUUID()), id,
                new VariantConfiguration(ProductFamily.APPAREL, ProductAttributeStandard.INITIAL, true, true,
                        ProductSize.apparel("M"), new ProductColour("BLACK")), fit, material);
        updates.update(new UpdateDraftProduct.Command(id, draft.revision(), new ProductContent("Coat", "revisionfixture"),
                List.of(variant), List.of(image)));
        var product = products.load(id).orElseThrow();
        bindings.bind(new BindProductImageAssociation.Command(id, product.revision(), image.id(), product.revision(),
                asset.assetId(), asset.assetRevision(), asset.sha256(), null));
        authority.subjects.put(id, List.of(new MediaSubject(image.id(), asset.assetId().toString(),
                asset.assetRevision(), product.revision(), null)));
        publishSearchFixture(publicationsToClean, product);
        return product;
    }

    @Test
    void boundedVariantProjectionMatchesStoredFactsAndRejectsRealOverflowSentinel() throws Exception {
        var apparel = fixture("mapping-apparel", false, true);
        var footwear = maximumFootwearProduct("mapping-footwear-" + UUID.randomUUID());
        var accessoryId = new ProductId("mapping-accessories-" + UUID.randomUUID());
        var accessory = new Product(accessoryId, ProductFamily.ACCESSORIES, ProductAttributeStandard.INITIAL, true, false);
        products.create(accessory);
        var oneSize = new ProductVariant(new ProductVariantId("mapping-one-size-" + UUID.randomUUID()), accessoryId,
                new VariantConfiguration(ProductFamily.ACCESSORIES, ProductAttributeStandard.INITIAL, true, false,
                        ProductSize.oneSize(), null), null, null);
        updates.update(new UpdateDraftProduct.Command(accessoryId, accessory.revision(),
                new ProductContent("Accessory", "Fixture description"), List.of(oneSize), List.of()));

        var persisted = List.of(apparel.id(), footwear.id(), accessoryId);
        var reads = transaction(transactionManager);
        reads.executeWithoutResult(status -> {
            var full = productStore.loadAll(persisted);
            var bounded = productStore.loadAllForFilteredSearch(persisted).orElseThrow();
            assertThat(bounded).extracting(Product::id).containsExactlyElementsOf(persisted);
            for (int index = 0; index < full.size(); index++) {
                var stored = full.get(index);
                assertThat(bounded.get(index).variants()).hasSize(stored.variants().size()).allSatisfy(projected -> {
                    var original = stored.variants().stream().filter(v -> v.id().equals(projected.id()))
                            .findFirst().orElseThrow();
                    assertThat(projected.productId()).isEqualTo(original.productId());
                    assertThat(projected.configuration()).isEqualTo(original.configuration());
                    assertThat(projected.fit()).isNull();
                    assertThat(projected.material()).isNull();
                });
            }
            var configuration = bounded.getLast().variants().getFirst().configuration();
            assertThat(configuration.colourApplicable()).isFalse();
            assertThat(configuration.colour()).isNull();
            assertThat(configuration.size()).isEqualTo(ProductSize.oneSize());

            // The deferrable uniqueness constraint lets this rollback-only transaction
            // present a 22nd physical row to the real mapper without committing invalid data.
            jdbc.sql("SET CONSTRAINTS product.product_variant_configuration_unique DEFERRED").update();
            assertThat(jdbc.sql("""
                    INSERT INTO product.product_variant
                        (variant_id,product_id,family,attribute_standard_version,size_applicable,colour_applicable,size_code,colour_code)
                    SELECT :extra,product_id,family,attribute_standard_version,size_applicable,colour_applicable,size_code,colour_code
                    FROM product.product_variant WHERE product_id=:owner LIMIT 1
                    """).param("extra", "mapping-overflow-" + UUID.randomUUID()).param("owner", footwear.id().value())
                    .update()).isOne();
            assertThat(jdbc.sql("SELECT count(*) FROM product.product_variant WHERE product_id=:owner")
                    .param("owner", footwear.id().value()).query(Integer.class).single()).isEqualTo(22);
            assertThat(productStore.loadAllForFilteredSearch(List.of(footwear.id()))).isEmpty();
            status.setRollbackOnly();
        });
        assertThat(reads.execute(status -> productStore.loadAllForFilteredSearch(List.of(footwear.id()))).orElseThrow()
                .getFirst().variants()).hasSize(21);

        publishSearchFixture(publicationsToClean, apparel);
        publishSearchFixture(publicationsToClean, footwear);
        var source = new PostgresSearchableProductRead(operations, jdbc);
        for (boolean withdrawn : List.of(false, true)) {
            if (withdrawn) withdrawSupportingBinding(apparel, apparel.media().getFirst());
            var current = persisted.stream().map(id -> products.load(id).orElseThrow()).toList();
            var individuallyVisible = current.stream().filter(product -> operations.authorizeVisibility(List.of(product))
                    .getFirst().outcome() == ProductVisibilityReadiness.VISIBLE)
                    .map(product -> product.id().value()).toList();
            assertThat(individuallyVisible).containsExactlyElementsOf(withdrawn
                    ? List.of(footwear.id().value()) : List.of(apparel.id().value(), footwear.id().value()));
            var batched = source.observePriceSearch(UUID.randomUUID(), System.nanoTime() + TimeUnit.SECONDS.toNanos(2))
                    .orElseThrow().products();
            assertThat(batched).extracting(ReadSearchableProducts.ProductDescription::productId)
                    .containsExactlyElementsOf(individuallyVisible);
        }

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

    @Test
    void priceSearchRejectsOverflowBeforePricingWithoutPublishingPartialItems() throws Exception {
        for (int index = 1; index <= 101; index++) {
            publishSearchFixture(publicationsToClean, maximumFootwearProduct("price-overflow-%03d".formatted(index)));
        }
        var workload = measureSearchWorkload();
        var pricingObservations = new AtomicInteger();
        var owner = new ObserveSearchBasePrices(basePrices, transactionManager);
        cleanupFixture.installPrice(workload.read(), (subjects, deadline) -> {
            pricingObservations.incrementAndGet();
            return owner.observe(subjects, deadline);
        }, (phase, elapsed) -> { }, json);
        try {
            var response = priceRequest("minPrice=25&pageSize=50");
            assertUnavailableWithoutItems(response);
            assertThat(workload.windows()).containsExactly(25, 25, 25, 26);
            assertThat(workload.retrievedRows().get()).isZero();
            assertThat(pricingObservations.get()).isZero();
            System.out.printf("PRICE overflow http=%d windows=%s variantRows=%d pricingObservations=%d%n",
                    response.getStatusCode().value(), workload.windows(), workload.retrievedRows().get(), pricingObservations.get());
        } finally {
            cleanupFixture.removeWorkload();
        }
    }

    @Autowired
    private org.springframework.data.jdbc.core.JdbcAggregateTemplate aggregateTemplate;

    private record SearchWorkload(PostgresSearchableProductRead read, ProductPersistencePort observed,
            List<Integer> windows, AtomicInteger retrievedRows) {}

    private SearchWorkload measureSearchWorkload() {
        return measureSearchWorkload(java.util.function.UnaryOperator.identity());
    }

    private SearchWorkload measureSearchWorkload(java.util.function.UnaryOperator<String> variantQuery) {
        var retrievedRows = new java.util.concurrent.atomic.AtomicInteger();
        var measuredJdbc = org.mockito.Mockito.mock(JdbcClient.class, org.mockito.AdditionalAnswers.delegatesTo(jdbc));
        org.mockito.Mockito.doAnswer(invocation -> measureVariantQuery(variantQuery.apply(invocation.getArgument(0)), retrievedRows))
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
        return new SearchWorkload(measured, observed, windows, retrievedRows);
    }

    @Test
    void measuresFilteredWorkloadAtNinetyNineOneHundredAndTheOverflowSentinel() throws Exception {
        var workload = measureSearchWorkload();
        var retrievedRows = workload.retrievedRows();
        var projectedTuples = new AtomicInteger();
        var windows = workload.windows();
        var measured = workload.read();
        var observed = workload.observed();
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

    private JdbcClient.StatementSpec measureVariantQuery(String sql, AtomicInteger retrievedRows) {
        var statement = jdbc.sql(sql);
        // Delegate to the real mapper. The timed path only counts already mapped rows.
        return (JdbcClient.StatementSpec) java.lang.reflect.Proxy.newProxyInstance(
                JdbcClient.StatementSpec.class.getClassLoader(), new Class<?>[] {JdbcClient.StatementSpec.class},
                (proxy, method, arguments) -> {
                    Object result;
                    try {
                        result = method.invoke(statement, arguments);
                    } catch (java.lang.reflect.InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                    if (result == statement) return proxy;
                    if (result instanceof JdbcClient.MappedQuerySpec<?> query) {
                        return countVariantRows(query, retrievedRows);
                    }
                    return result;
                });
    }

    private static <T> JdbcClient.MappedQuerySpec<T> countVariantRows(
            JdbcClient.MappedQuerySpec<T> query, AtomicInteger retrievedRows) {
        return new JdbcClient.MappedQuerySpec<>() {
            @Override public java.util.stream.Stream<T> stream() {
                return query.stream().peek(row -> retrievedRows.incrementAndGet());
            }
            @Override public List<T> list() {
                var rows = query.list();
                retrievedRows.addAndGet(rows.size());
                return rows;
            }
        };
    }

    private void assertUnavailableWithoutItems(org.springframework.http.ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().path("code").asText()).isEqualTo("SEARCH_UNAVAILABLE");
        assertThat(response.getBody().has("items")).isFalse();
        assertThat(response.getBody().has("nextCursor")).isFalse();
    }

    private Product maximumFootwearProduct(String identifier) throws Exception {
        return maximumFootwearProduct(identifier, new ProductContent("Shoe", "Black shoe"));
    }

    private Product maximumFootwearProduct(String identifier, ProductContent content) throws Exception {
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
        updates.update(new UpdateDraftProduct.Command(id, draft.revision(), content,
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
