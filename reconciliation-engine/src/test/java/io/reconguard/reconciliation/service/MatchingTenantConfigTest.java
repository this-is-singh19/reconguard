package io.reconguard.reconciliation.service;

import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.config.WindowProperties;
import io.reconguard.reconciliation.repository.GatewayProfileRepository;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static io.reconguard.reconciliation.service.MatchingTestKit.ORDER;
import static io.reconguard.reconciliation.service.MatchingTestKit.T0;
import static io.reconguard.reconciliation.service.MatchingTestKit.TENANT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G2.3 + G2.2: matching reads the tenant's rules, and compares amounts at the currency's minor-unit precision. */
class MatchingTenantConfigTest {

    private MatchingTestKit kit;

    @BeforeEach
    void setUp() {
        kit = new MatchingTestKit();
        when(kit.repo.linkAndMatch(any(), any(), any(), any())).thenReturn(1);
    }

    private static TransactionEvent ev(String id, TransactionEventType type, String amt, String ccy, Instant ts, String gateway) {
        return new TransactionEvent(id, TENANT, ORDER, new MonetaryAmount(new BigDecimal(amt), ccy), type, ts,
                gateway, null, null);
    }

    private void rules(TenantConfig cfg) {
        when(kit.tenantConfigs.get(TENANT)).thenReturn(cfg.resolved(new BigDecimal("0.02"), Duration.ofSeconds(120)));
    }

    private void bufferedOrder(String amt, String ccy, Instant ts) {
        when(kit.buffer.getBufferedCounterparty(TENANT, ORDER, TransactionEventType.ORDER))
                .thenReturn(ev("o", TransactionEventType.ORDER, amt, ccy, ts, null));
    }

    private void assertMatched() {
        verify(kit.buffer).removeEvent(TENANT, ORDER, TransactionEventType.ORDER);
    }

    private void assertNotMatched() {
        verify(kit.buffer, never()).removeEvent(any(), any(), any());
    }

    @Test
    void tenantToleranceWiderThanGlobalMatches() {
        rules(new TenantConfig(new BigDecimal("0.50"), null, null, null, null));
        bufferedOrder("100.00", "USD", T0);
        kit.service.reconcile(ev("p", TransactionEventType.PAYMENT, "100.40", "USD", T0, null));
        assertMatched();
    }

    @Test
    void tenantToleranceTighterThanGlobalDoesNotMatch() {
        rules(new TenantConfig(BigDecimal.ZERO, null, null, null, null));
        bufferedOrder("100.00", "USD", T0);
        kit.service.reconcile(ev("p", TransactionEventType.PAYMENT, "100.01", "USD", T0, null));
        assertNotMatched();
    }

    @Test
    void tenantTimeWindowIsUsed() {
        rules(new TenantConfig(null, 600L, null, null, null));
        bufferedOrder("100.00", "USD", T0);
        kit.service.reconcile(ev("p", TransactionEventType.PAYMENT, "100.00", "USD", T0.plusSeconds(500), null));
        assertMatched();
    }

    @Test
    void defaultsApplyForTenantWithoutConfig() {
        bufferedOrder("100.00", "USD", T0);
        kit.service.reconcile(ev("p", TransactionEventType.PAYMENT, "100.00", "USD", T0.plusSeconds(500), null));
        assertNotMatched();
    }

    @Test
    void jpyIsComparedAtWholeYen() {
        // tolerance 0.02 is below one yen: 1000 vs 1001 must not match even though the raw difference is "1"
        bufferedOrder("1000", "JPY", T0);
        kit.service.reconcile(ev("p", TransactionEventType.PAYMENT, "1001", "JPY", T0, null));
        assertNotMatched();
    }

    @Test
    void subMinorUnitNoiseIsIgnoredAtMinorUnitPrecision() {
        // 100.004 and 100.00 are the same amount in USD cents
        rules(new TenantConfig(BigDecimal.ZERO, null, null, null, null));
        bufferedOrder("100.00", "USD", T0);
        kit.service.reconcile(ev("p", TransactionEventType.PAYMENT, "100.004", "USD", T0, null));
        assertMatched();
    }

    @Test
    void disabledGatewayLegIsDroppedWithoutPersisting() {
        rules(new TenantConfig(null, null, null, null, Set.of("stripe")));
        kit.service.reconcile(ev("p", TransactionEventType.PAYMENT, "100.00", "USD", T0, "paypal"));
        verify(kit.repo, never()).save(any());
        verify(kit.inbox, never()).save(any());
        verify(kit.buffer, never()).bufferEvent(any());
    }

    @Test
    void enabledGatewayIsProcessed() {
        rules(new TenantConfig(null, null, null, null, Set.of("stripe")));
        kit.service.reconcile(ev("p", TransactionEventType.PAYMENT, "100.00", "USD", T0, "stripe"));
        verify(kit.buffer).bufferEvent(any());
    }

    @Test
    void slaPrecedenceTenantConfigThenProfileThenDefault() {
        GatewayProfileRepository profiles = mock(GatewayProfileRepository.class);
        LegSlaResolver resolver = new LegSlaResolver(profiles, new WindowProperties(null, Duration.ofMinutes(5)));
        TenantConfig cfg = new TenantConfig(null, null, Map.of("sepa", 172800L), null, null);
        assertThat(resolver.slaFor(TENANT, "sepa", cfg)).isEqualTo(Duration.ofHours(48));
        assertThat(resolver.slaFor(TENANT, "card", cfg)).isEqualTo(Duration.ofMinutes(5));
        assertThat(resolver.slaFor(TENANT, "sepa", null)).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void configValidation() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new TenantConfig(new BigDecimal("-1"), null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new TenantConfig(null, 0L, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new TenantConfig(null, null, Map.of("x", 0L), null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
