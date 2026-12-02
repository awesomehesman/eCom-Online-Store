package com.enterprise.fashion.ecommerce.inventory.application.usecase;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationAuthority.*;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPersistencePort;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPersistencePort.Operation;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPersistencePort.Stored;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPolicyPort.Policy;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.ReservationPolicyPort.Scope;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.ApprovalRequirement;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.Currentness;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.LocationEvidence;
import com.enterprise.fashion.ecommerce.inventory.application.port.out.StockInitializationAuthority.LocationStatus;
import com.enterprise.fashion.ecommerce.inventory.application.query.ObserveInventoryProductAssociation;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.ManageStockReservations.Availability;
import com.enterprise.fashion.ecommerce.inventory.application.usecase.ManageStockReservations.Mutation;
import com.enterprise.fashion.ecommerce.inventory.domain.model.InventoryResourceReference;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock;
import com.enterprise.fashion.ecommerce.inventory.domain.model.Stock.Resource;
import com.enterprise.fashion.ecommerce.inventory.domain.model.StockReservation;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.ConfirmedAssociation;
import com.enterprise.fashion.ecommerce.product.application.api.ProductVariantEvidence.Lifecycle;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ManageStockReservationsTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Duration HOLD = Duration.ofSeconds(10);
    private final UUID actor = UUID.randomUUID();
    private final Resource resource = new Resource(new InventoryResourceReference("product", "variant"), "location");
    private final Intent intent = new Intent(UUID.randomUUID(), Action.RESERVE, UUID.randomUUID(), resource, "checkout", 5, "test");
    private final Policy policy = new Policy("policy", "location", Scope.FIXED_STOCK_RESERVATIONS_ONLY, HOLD);
    private final ReservationPersistencePort storage = mock(ReservationPersistencePort.class);

    @Test
    void validatesDurationQuantityAndDeadlineWithoutImplicitDefaults() {
        var initialized = service(policy, this::grant);
        assertThat(initialized.execute(null)).isEqualTo(Mutation.INVALID);
        assertThat(initialized.reconcile(null)).isEqualTo(Mutation.INVALID);
        assertThat(initialized.available(null).status()).isEqualTo(Availability.INCONSISTENT);
        assertThat(service(null, this::grant).execute(intent)).isEqualTo(Mutation.UNAVAILABLE);
        for (Duration invalid : new Duration[] {null, Duration.ZERO, Duration.ofNanos(1), Duration.ofSeconds(-1),
                Duration.ofSeconds(Long.MAX_VALUE)}) {
            assertThat(service(new Policy("policy", "location", Scope.FIXED_STOCK_RESERVATIONS_ONLY, invalid), this::grant)
                    .execute(intent)).isEqualTo(Mutation.INVALID);
        }
        assertThatThrownBy(() -> new Intent(intent.operation(), intent.action(), intent.reservation(),
                resource, intent.checkout(), 0, "test")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void checksExactAndCurrentAuthorityBeforeStorage() {
        assertThat(service(policy, c -> new Unavailable()).execute(intent)).isEqualTo(Mutation.UNAVAILABLE);
        assertThat(service(policy, c -> new Denied()).execute(intent)).isEqualTo(Mutation.DENIED);
        assertThat(service(policy, c -> new Grant(c, actor, Currentness.REVOKED, "assignment", "assurance",
                "decision", ApprovalRequirement.NOT_REQUIRED, null)).execute(intent)).isEqualTo(Mutation.INVALID);
        var substituted = new Intent(intent.operation(), intent.action(), intent.reservation(), resource, "other", 5, "test");
        assertThat(service(policy, c -> grant(new Context(c.use(), substituted, c.product(), c.location(), c.policy())))
                .execute(intent)).isEqualTo(Mutation.INVALID);
        verifyNoInteractions(storage);
    }

    @Test
    void usesTrustedCreationAndPolicyDurationAndDistinguishesExactReplay() {
        ready();
        when(storage.append(any(), eq(NOW), eq(NOW.plus(HOLD)), isNull())).thenReturn(true);
        assertThat(service(policy, this::grant).execute(intent)).isEqualTo(Mutation.COMMITTED);
        verify(storage).append(any(), eq(NOW), eq(NOW.plus(HOLD)), isNull());
        when(storage.operation(intent.operation())).thenReturn(Optional.of(new Operation(intent, NOW.plus(HOLD))));
        assertThat(service(policy, this::grant).execute(intent)).isEqualTo(Mutation.REPLAYED);
        var changed = new Intent(intent.operation(), intent.action(), intent.reservation(), resource, "checkout", 4, "test");
        assertThat(service(policy, this::grant).execute(changed)).isEqualTo(Mutation.CONFLICT);
        assertThat(service(policy, this::grant).reconcile(intent)).isEqualTo(Mutation.COMMITTED);
        assertThat(service(policy, this::grant).reconcile(changed)).isEqualTo(Mutation.CONFLICT);
    }

    @Test
    void terminalExpiryAndReleaseDoNotCreateAnotherEffect() {
        ready();
        var targeted = new Intent(UUID.randomUUID(), Action.RELEASE, intent.reservation(), resource, "checkout", 5, "release");
        var expired = new StockReservation(intent.reservation(), resource, "checkout", 5, NOW.minusSeconds(10), NOW);
        when(storage.reservation(intent.reservation())).thenReturn(Optional.of(new Stored(expired, intent.operation(), false)));
        assertThat(service(policy, this::grant).execute(targeted)).isEqualTo(Mutation.EXPIRED);
        var active = new StockReservation(intent.reservation(), resource, "checkout", 5, NOW, NOW.plus(HOLD));
        when(storage.reservation(intent.reservation())).thenReturn(Optional.of(new Stored(active, intent.operation(), true)));
        assertThat(service(policy, this::grant).execute(targeted)).isEqualTo(Mutation.RELEASED);
        when(storage.reservation(intent.reservation())).thenReturn(Optional.of(new Stored(active, intent.operation(), false)));
        when(storage.append(any(), eq(NOW), eq(NOW.plus(HOLD)), eq(intent.operation()))).thenReturn(true);
        assertThat(service(policy, this::grant).execute(targeted)).isEqualTo(Mutation.COMMITTED);
    }

    @Test
    void availabilityRetainsZeroUnknownScopeMissingStockAndInconsistency() {
        var useCase = service(policy, this::grant);
        assertThat(useCase.available(resource).status()).isEqualTo(Availability.NO_STOCK);
        for (Scope unproven : List.of(Scope.UNKNOWN, Scope.COMMITMENTS_NOT_EXCLUDED,
                Scope.SAFETY_STOCK_UNRESOLVED, Scope.FIXED_STOCK_NOT_ESTABLISHED)) {
            var observed = service(new Policy("policy", "location", unproven, HOLD), this::grant).available(resource);
            assertThat(observed.status()).isEqualTo(Availability.UNKNOWN_OBLIGATIONS);
            assertThat(observed.quantity()).isNull();
        }
        ready();
        assertThat(useCase.available(resource).quantity()).isEqualTo(20L);
        when(storage.activeQuantities(resource, NOW)).thenReturn(List.of(20L));
        assertThat(useCase.available(resource).status()).isEqualTo(Availability.ZERO);
        when(storage.activeQuantities(resource, NOW)).thenReturn(List.of(Long.MAX_VALUE, 1L));
        assertThat(useCase.available(resource).status()).isEqualTo(Availability.INCONSISTENT);
        when(storage.observeTime(resource, NOW)).thenReturn(false);
        assertThat(useCase.available(resource).status()).isEqualTo(Availability.UNAVAILABLE);
        assertThat(useCase.available(resource).quantity()).isNull();
    }

    @Test
    void reconciliationSeparatesMissingMalformedAndUnavailableEvidence() {
        var useCase = service(policy, this::grant);
        assertThat(useCase.reconcile(intent)).isEqualTo(Mutation.ABSENT);
        doThrow(new IllegalArgumentException("malformed evidence")).when(storage).operation(intent.operation());
        assertThat(useCase.reconcile(intent)).isEqualTo(Mutation.INVALID);
        doThrow(new DataAccessResourceFailureException("unavailable")).when(storage).operation(intent.operation());
        assertThat(useCase.reconcile(intent)).isEqualTo(Mutation.UNAVAILABLE);
    }

    private void ready() {
        when(storage.lockStock(resource)).thenReturn(Optional.of(new Stock(resource, 20)));
        when(storage.observeTime(resource, NOW)).thenReturn(true);
        when(storage.activeQuantities(resource, NOW)).thenReturn(List.of());
    }

    private ManageStockReservations service(Policy supplied, ReservationAuthority authority) {
        return new ManageStockReservations(new ObserveInventoryProductAssociation((p, v) ->
                new ConfirmedAssociation(p, v, Lifecycle.DRAFT, "revision")),
                location -> new LocationEvidence(location, LocationStatus.ELIGIBLE, "location"), r -> supplied,
                authority, storage, Clock.fixed(NOW, ZoneOffset.UTC), TransactionOperations.withoutTransaction());
    }

    private Grant grant(Context context) {
        return new Grant(context, actor, Currentness.CURRENT, "assignment", "assurance",
                "decision", ApprovalRequirement.NOT_REQUIRED, null);
    }
}
