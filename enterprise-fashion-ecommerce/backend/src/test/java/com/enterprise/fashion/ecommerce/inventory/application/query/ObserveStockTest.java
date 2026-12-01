package com.enterprise.fashion.ecommerce.inventory.application.query;

import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Intent;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.LocationEvidence;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.LocationStatus;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.Lifecycle;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionOperations;

import static com.enterprise.fashion.ecommerce.inventory.application.query.ObserveStock.Status.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ObserveStockTest {
    private final Stock.Resource resource = new Stock.Resource(new InventoryResourceReference("product", "variant"), "location");
    private final StockPersistencePort store = mock(StockPersistencePort.class);
    private final ConfirmedAssociation archived = new ConfirmedAssociation("product", "variant", Lifecycle.ARCHIVED, "rev");
    private final LocationEvidence location = new LocationEvidence("location", LocationStatus.ELIGIBLE, "evidence");

    @Test
    void wholeUnitQuantityBoundariesAndArchivedObservationPreserveZero() {
        var useCase = observe(archived, location);
        when(store.find(resource)).thenReturn(Optional.empty());
        assertThat(useCase.observe(resource)).isEqualTo(new ObserveStock.Result(ABSENT, null));
        for (long quantity : new long[] {0, 4, Long.MAX_VALUE}) {
            var stock = new Stock(resource, quantity);
            when(store.find(resource)).thenReturn(Optional.of(new Intent(UUID.randomUUID(), stock, "test")));
            assertThat(useCase.observe(resource)).isEqualTo(new ObserveStock.Result(PRESENT, stock));
        }
        assertThatThrownBy(() -> new Stock(resource, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Stock(null, 0)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new Stock.Resource(resource.association(), null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void doesNotCollapseUpstreamOrLocationFailureIntoStockAbsence() {
        assertThat(observe(new ProductVariantEvidence.ProductAbsent(), location).observe(resource).status()).isEqualTo(PRODUCT_ABSENT);
        assertThat(observe(new ProductVariantEvidence.VariantNotAssociated(), location).observe(resource).status())
                .isEqualTo(VARIANT_NOT_ASSOCIATED);
        assertThat(observe(new ProductVariantEvidence.Unavailable(), location).observe(resource).status()).isEqualTo(UNAVAILABLE);
        assertThat(observe(archived, new LocationEvidence("location", LocationStatus.UNAVAILABLE, null))
                .observe(resource).status()).isEqualTo(UNAVAILABLE);
        assertThat(observe(archived, new LocationEvidence("location", LocationStatus.INELIGIBLE, null))
                .observe(resource).status()).isEqualTo(LOCATION_INELIGIBLE);
        assertThat(observe(archived, new LocationEvidence("other", LocationStatus.ELIGIBLE, "evidence"))
                .observe(resource).status()).isEqualTo(INCONSISTENT);
        verifyNoInteractions(store);
    }

    @Test
    void distinguishesStorageConflictInconsistencyAndUnavailability() {
        var useCase = observe(archived, location);
        when(store.find(resource)).thenReturn(Optional.of(new Intent(UUID.randomUUID(), new Stock(
                new Stock.Resource(new InventoryResourceReference("other", "variant"), "location"), 0), "test")));
        assertThat(useCase.observe(resource)).isEqualTo(new ObserveStock.Result(CONFLICT, null));
        when(store.find(resource)).thenThrow(new IllegalStateException("inconsistent"));
        assertThat(useCase.observe(resource)).isEqualTo(new ObserveStock.Result(INCONSISTENT, null));
        doThrow(new DataAccessResourceFailureException("unavailable")).when(store).find(resource);
        assertThat(useCase.observe(resource)).isEqualTo(new ObserveStock.Result(UNAVAILABLE, null));
    }

    private ObserveStock observe(ProductVariantEvidence.Result product, LocationEvidence evidence) {
        return new ObserveStock(new ObserveInventoryProductAssociation((p, v) -> product), l -> evidence,
                store, TransactionOperations.withoutTransaction());
    }
}
