package com.enterprise.fashion.ecommerce.category.acceptance;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@Testcontainers
class CategoryMigrationCompatibilityIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRESQL = new PostgreSQLContainer<>("postgres:18");

    @Test
    void cleanMigrationInstallsDeferredCategoryRelationships() {
        var source = database("category_clean");
        var flyway = Flyway.configure().dataSource(source).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(32);
        var jdbc = JdbcClient.create(source);
        assertThat(jdbc.sql("""
                SELECT c.relname FROM pg_class c JOIN pg_namespace n ON c.relnamespace = n.oid
                WHERE n.nspname = 'category' AND c.relkind = 'r' AND c.relname LIKE 'category%' ORDER BY c.relname
                """).query(String.class).list()).containsExactly("category", "category_audit", "category_operation");
        assertThat(jdbc.sql("""
                SELECT count(*) FROM pg_constraint
                WHERE connamespace = 'category'::regnamespace AND contype = 'f'
                  AND condeferrable AND condeferred AND convalidated AND conrelid <> 'category.lifecycle_operation'::regclass
                """).query(Integer.class).single()).isEqualTo(4);
        validateHistoryAndNoOp("clean", flyway, jdbc);
    }

    @ParameterizedTest
    @ValueSource(strings = {"29", "29.1", "30"})
    void upgradePreservesProductAndPricingAndMaintainsCoverageWitness(String baseline) {
        var source = database("category_from_" + baseline.replace('.', '_'));
        var original = Flyway.configure().dataSource(source).target(baseline).load();
        original.migrate();
        assertThat(original.info().current().getVersion().getVersion()).isEqualTo(baseline);
        var jdbc = JdbcClient.create(source);
        insertProduct(jdbc, "before-upgrade");
        var revision = UUID.randomUUID();
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(status -> {
            jdbc.sql("""
                    INSERT INTO pricing.base_price_subject (variant_reference, product_reference, head_revision)
                    VALUES ('fixture-variant', 'before-upgrade', :revision)
                    """).param("revision", revision.toString()).update();
            jdbc.sql("""
                    INSERT INTO pricing.base_price_revision
                        (variant_reference, product_reference, revision, kind, amount, currency)
                    VALUES ('fixture-variant', 'before-upgrade', :revision, 'ASSIGN', 123.45, 'ZAR')
                    """).param("revision", revision.toString()).update();
        });
        UUID previousIncarnation = baseline.equals("29") ? null : incarnation(jdbc);
        long previousGeneration = previousIncarnation == null ? 0 : generation(jdbc);

        var upgraded = Flyway.configure().dataSource(source).load();
        assertThat(upgraded.migrate().migrationsExecuted).isEqualTo(switch (baseline) { case "29" -> 3; case "29.1" -> 2; default -> 1; });
        assertThat(jdbc.sql("SELECT lifecycle FROM product.product WHERE product_id = 'before-upgrade'")
                .query(String.class).single()).isEqualTo("DRAFT");
        assertThat(jdbc.sql("""
                SELECT r.amount FROM pricing.base_price_subject s JOIN pricing.base_price_revision r
                  ON r.variant_reference = s.variant_reference AND r.revision = s.head_revision
                WHERE s.variant_reference = 'fixture-variant' AND s.product_reference = 'before-upgrade'
                  AND r.revision = :revision AND r.currency = 'ZAR'
                """).param("revision", revision.toString()).query(BigDecimal.class).single()).isEqualByComparingTo("123.45");
        UUID currentIncarnation = incarnation(jdbc);
        assertThat(currentIncarnation).isNotEqualTo(new UUID(0, 0));
        if (previousIncarnation != null) {
            assertThat(currentIncarnation).isEqualTo(previousIncarnation);
        }
        assertThat(generation(jdbc)).isEqualTo(previousGeneration);
        insertProduct(jdbc, "after-upgrade");
        assertThat(generation(jdbc)).isEqualTo(previousGeneration + 1);
        assertThat(incarnation(jdbc)).isEqualTo(currentIncarnation);
        validateHistoryAndNoOp("from-" + baseline, upgraded, jdbc);
    }

    private static DriverManagerDataSource database(String name) {
        var admin = new DriverManagerDataSource(POSTGRESQL.getJdbcUrl(), POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
        JdbcClient.create(admin).sql("CREATE DATABASE " + name).update();
        return new DriverManagerDataSource(POSTGRESQL.getJdbcUrl()
                .replace("/" + POSTGRESQL.getDatabaseName(), "/" + name), POSTGRESQL.getUsername(), POSTGRESQL.getPassword());
    }

    private static void insertProduct(JdbcClient jdbc, String id) {
        jdbc.sql("""
                INSERT INTO product.product
                    (product_id, lifecycle, family, attribute_standard_version, size_applicable, colour_applicable)
                VALUES (:id, 'DRAFT', 'Apparel', '1.0.0', true, true)
                """).param("id", id).update();
    }

    private static UUID incarnation(JdbcClient jdbc) {
        return jdbc.sql("SELECT incarnation FROM product.search_coverage_witness").query(UUID.class).single();
    }

    private static long generation(JdbcClient jdbc) {
        return jdbc.sql("SELECT generation FROM product.search_coverage_witness").query(Long.class).single();
    }

    private static void validateHistoryAndNoOp(String scenario, Flyway flyway, JdbcClient jdbc) {
        flyway.validate();
        var expected = Stream.concat(IntStream.rangeClosed(1, 29).mapToObj(Integer::toString),
                Stream.of("29.1", "30", "31")).toList();
        var history = jdbc.sql("""
                SELECT installed_rank, version, script, success FROM flyway_schema_history ORDER BY installed_rank
                """).query((rs, row) -> new Migration(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getBoolean(4))).list();
        assertThat(history).extracting(Migration::version).containsExactlyElementsOf(expected);
        assertThat(history).extracting(Migration::rank).containsExactlyElementsOf(IntStream.rangeClosed(1, 32).boxed().toList());
        assertThat(history).allMatch(Migration::success);
        assertThat(history.get(29).script()).isEqualTo("V29_1__create_product_search_coverage_witness.sql");
        assertThat(history.get(30).script()).isEqualTo("V30__create_category_domain.sql");
        assertThat(history.get(31).script()).isEqualTo("V31__create_category_classification_and_navigation.sql");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        history.forEach(row -> System.out.printf("CATEGORY-MIGRATION\t%s\t%d\t%s\t%s\t%b%n",
                scenario, row.rank(), row.version(), row.script(), row.success()));
    }

    private record Migration(int rank, String version, String script, boolean success) {
    }
}
