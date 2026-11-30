package com.enterprise.fashion.ecommerce.customer.domain.model;

import java.time.Instant;
import java.util.UUID;

import com.enterprise.fashion.ecommerce.customer.application.port.out.RegistrationIntentPersistencePort;
import com.enterprise.fashion.ecommerce.customer.application.port.out.RegistrationIntentPersistencePort.Outcome;
import com.enterprise.fashion.ecommerce.customer.application.usecase.DurableRegistrationIntents;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RegistrationIntentTest {
    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

    @Test
    void validatesBindingDatesAndRequiredTypedValues() {
        var id = new RegistrationIntent.Id(UUID.randomUUID());
        var deadline = NOW.plusSeconds(604_800);
        var intent = new RegistrationIntent(id, NOW, deadline);
        assertThat(intent.eligibleAt(NOW.minusNanos(1))).isFalse();
        assertThat(intent.eligibleAt(NOW)).isTrue();
        assertThat(intent.eligibleAt(deadline.minusNanos(1))).isTrue();
        assertThat(intent.eligibleAt(deadline)).isFalse();
        assertThatThrownBy(() -> new RegistrationIntent(id, NOW, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RegistrationIntent(null, NOW, deadline)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RegistrationIntent.Id(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RegistrationIntent.ProtectedScope(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RegistrationIntent.IdempotencyKey(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void opaqueReferencesAndIntentDiagnosticsAreRedacted() {
        var value = UUID.randomUUID();
        var id = new RegistrationIntent.Id(value);
        var scope = new RegistrationIntent.ProtectedScope(value);
        var key = new RegistrationIntent.IdempotencyKey(value);
        var intent = new RegistrationIntent(id, NOW, NOW.plusSeconds(604_800));
        for (Object diagnostic : new Object[]{intent, id, scope, key, new Outcome.Existing(intent)}) {
            assertThat(diagnostic.toString()).doesNotContain(value.toString());
        }
    }

    @Test
    void missingScopeOrKeyFailsBeforeStorageAccess() {
        var persistence = mock(RegistrationIntentPersistencePort.class);
        var useCase = new DurableRegistrationIntents(persistence);
        var key = new RegistrationIntent.IdempotencyKey(UUID.randomUUID());
        var scope = new RegistrationIntent.ProtectedScope(UUID.randomUUID());
        assertThat(useCase.accept(null, key)).isEqualTo(Outcome.Status.DENIED);
        assertThat(useCase.observe(scope, null)).isEqualTo(Outcome.Status.DENIED);
        verifyNoInteractions(persistence);
    }

    @Test
    void observationAndWriteUncertaintyRemainDistinct() {
        var persistence = mock(RegistrationIntentPersistencePort.class);
        var useCase = new DurableRegistrationIntents(persistence);
        var scope = new RegistrationIntent.ProtectedScope(UUID.randomUUID());
        var key = new RegistrationIntent.IdempotencyKey(UUID.randomUUID());
        when(persistence.accept(scope, key)).thenReturn(Outcome.Status.UNCERTAIN);
        when(persistence.observe(scope, key)).thenReturn(Outcome.Status.UNAVAILABLE);
        assertThat(useCase.accept(scope, key)).isEqualTo(Outcome.Status.UNCERTAIN);
        assertThat(useCase.observe(scope, key)).isEqualTo(Outcome.Status.UNAVAILABLE);
    }
}
