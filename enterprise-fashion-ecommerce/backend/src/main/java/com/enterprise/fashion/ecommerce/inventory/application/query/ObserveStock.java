package com.enterprise.fashion.ecommerce.inventory.application.query;

import java.util.Objects;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Locations;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.LocationStatus;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Internal on-hand observation only. It supplies no availability or purchase decision. */
public final class ObserveStock {
    public enum Status { PRESENT, ABSENT, PRODUCT_ABSENT, VARIANT_NOT_ASSOCIATED, LOCATION_INELIGIBLE,
        INCONSISTENT, CONFLICT, UNAVAILABLE }
    public record Result(Status status, Stock stock) {
        public Result {
            Objects.requireNonNull(status);
            if ((status == Status.PRESENT) != (stock != null)) throw new IllegalArgumentException("Invalid Stock outcome");
        }
    }

    private final ObserveInventoryProductAssociation products;
    private final Locations locations;
    private final StockPersistencePort storage;
    private final TransactionOperations reads;

    public ObserveStock(ObserveInventoryProductAssociation products, Locations locations,
            StockPersistencePort storage, TransactionOperations reads) {
        this.products = Objects.requireNonNull(products);
        this.locations = Objects.requireNonNull(locations);
        this.storage = Objects.requireNonNull(storage);
        this.reads = Objects.requireNonNull(reads);
    }

    public Result observe(Resource resource) {
        Objects.requireNonNull(resource);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Stock observation must own its transaction");
        }
        try {
            var association = products.observe(resource.association());
            if (association instanceof ObserveInventoryProductAssociation.ReferenceMismatch) return result(Status.INCONSISTENT);
            if (association instanceof ObserveInventoryProductAssociation.NotConfirmed failure) {
                return switch (failure.product()) {
                    case ProductVariantEvidence.ProductAbsent ignored -> result(Status.PRODUCT_ABSENT);
                    case ProductVariantEvidence.VariantNotAssociated ignored -> result(Status.VARIANT_NOT_ASSOCIATED);
                    case ProductVariantEvidence.Unavailable ignored -> result(Status.UNAVAILABLE);
                    default -> result(Status.INCONSISTENT);
                };
            }
            var location = locations.observe(resource.location());
            if (location == null || !resource.location().equals(location.location()) || location.status() == null) {
                return result(Status.INCONSISTENT);
            }
            if (location.status() == LocationStatus.UNAVAILABLE) return result(Status.UNAVAILABLE);
            if (location.status() != LocationStatus.ELIGIBLE) return result(Status.LOCATION_INELIGIBLE);
            if (!location.matches(resource.location())) return result(Status.INCONSISTENT);
            return Objects.requireNonNull(reads.execute(status -> storage.find(resource).map(found ->
                    found.stock().resource().equals(resource) ? new Result(Status.PRESENT, found.stock())
                            : result(Status.CONFLICT)).orElseGet(() -> result(Status.ABSENT))));
        } catch (DataAccessException | TransactionException unavailable) {
            return result(Status.UNAVAILABLE);
        } catch (IllegalArgumentException | IllegalStateException inconsistent) {
            return result(Status.INCONSISTENT);
        }
    }

    private static Result result(Status status) { return new Result(status, null); }
}
