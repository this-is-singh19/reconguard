package io.reconguard.reconciliation.tenant.config;

import io.reconguard.reconciliation.config.MatchingToleranceConfig;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TenantConfigServiceTest {

    private final TenantConfigRepository repo = mock(TenantConfigRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final MatchingToleranceConfig defaults = new MatchingToleranceConfig(new BigDecimal("0.02"), Duration.ofSeconds(120));
    private final Instant[] now = {Instant.parse("2026-01-01T00:00:00Z")};
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now[0]; }
    };

    private TenantConfigService service() {
        return new TenantConfigService(repo, defaults, events, clock);
    }

    @Test
    void noStoredConfigUsesGlobalDefaults() {
        when(repo.findJson("t1")).thenReturn(Optional.empty());
        TenantConfig cfg = service().get("t1");
        assertThat(cfg.amountTolerance()).isEqualByComparingTo("0.02");
        assertThat(cfg.matchTimeWindow()).isEqualTo(Duration.ofSeconds(120));
        assertThat(cfg.isGatewayEnabled("anything")).isTrue();
    }

    @Test
    void storedOverridesWinAndUnsetFieldsFallBack() {
        when(repo.findJson("t1")).thenReturn(Optional.of(
                "{\"amountTolerance\":0.5,\"gatewaySlaSeconds\":{\"sepa\":86400},\"enabledGateways\":[\"stripe\",\"sepa\"],\"autoResolveEnabled\":true,\"unknown\":1}"));
        TenantConfig cfg = service().get("t1");
        assertThat(cfg.amountTolerance()).isEqualByComparingTo("0.5");
        assertThat(cfg.matchTimeWindow()).isEqualTo(Duration.ofSeconds(120));
        assertThat(cfg.gatewaySlaSeconds()).containsEntry("sepa", 86400L);
        assertThat(cfg.autoResolveEnabled()).isTrue();
        assertThat(cfg.isGatewayEnabled("paypal")).isFalse();
        assertThat(cfg.isGatewayEnabled("stripe")).isTrue();
    }

    @Test
    void unreadableJsonFallsBackToDefaults() {
        when(repo.findJson("t1")).thenReturn(Optional.of("{not json"));
        assertThat(service().get("t1").amountTolerance()).isEqualByComparingTo("0.02");
    }

    @Test
    void cachedUntilTtlThenReloaded() {
        when(repo.findJson("t1")).thenReturn(Optional.empty());
        TenantConfigService svc = service();
        svc.get("t1");
        svc.get("t1");
        verify(repo, times(1)).findJson("t1");
        now[0] = now[0].plus(TenantConfigService.CACHE_TTL).plusSeconds(1);
        svc.get("t1");
        verify(repo, times(2)).findJson("t1");
    }

    @Test
    void updateSavesEvictsCachePublishesEvent() {
        when(repo.findJson("t1")).thenReturn(Optional.empty());
        when(repo.saveJson(anyString(), anyString())).thenReturn(true);
        TenantConfigService svc = service();
        svc.get("t1");

        TenantConfig change = new TenantConfig(new BigDecimal("1.00"), null, Map.of("sepa", 3600L), false, Set.of("sepa"));
        assertThat(svc.update("t1", change)).isTrue();

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(repo).saveJson(org.mockito.ArgumentMatchers.eq("t1"), json.capture());
        assertThat(json.getValue()).contains("\"amountTolerance\":1.00").contains("sepa").doesNotContain("matchTimeWindowSeconds");
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(events).publishEvent(event.capture());
        assertThat(event.getValue()).isEqualTo(new TenantConfigChangedEvent("t1", change));

        svc.get("t1");   // cache was evicted
        verify(repo, times(2)).findJson("t1");
    }

    @Test
    void updateOfUnknownTenantReturnsFalseAndPublishesNothing() {
        when(repo.saveJson(anyString(), anyString())).thenReturn(false);
        assertThat(service().update("ghost", TenantConfig.empty())).isFalse();
        org.mockito.Mockito.verifyNoInteractions(events);
    }
}
