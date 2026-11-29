package io.reconguard.reconciliation.service;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import io.reconguard.reconciliation.tenant.config.TenantConfigService;
import io.reconguard.reconciliation.domain.PendingLeg;
import io.reconguard.reconciliation.domain.TransactionRecord;
import io.reconguard.reconciliation.metrics.ReconMetrics;
import io.reconguard.reconciliation.repository.InboxMessageRepository;
import io.reconguard.reconciliation.repository.MatchGroupRepository;
import io.reconguard.reconciliation.repository.PendingLegRepository;
import io.reconguard.reconciliation.repository.ReconciliationFailureRepository;
import io.reconguard.reconciliation.repository.TransactionRepository;
import io.reconguard.reconciliation.window.WindowBufferService;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Mock wiring shared by the matching engine unit tests. Pending-leg claims succeed by default. */
class MatchingTestKit {

    static final String TENANT = "tenant-100";
    static final String ORDER = "order-555";
    static final Instant T0 = Instant.parse("2026-07-25T10:00:00Z");

    final TransactionRepository repo = mock(TransactionRepository.class);
    final PendingLegRepository pending = mock(PendingLegRepository.class);
    final MatchGroupRepository groups = mock(MatchGroupRepository.class);
    final ReconciliationFailureRepository failures = mock(ReconciliationFailureRepository.class);
    final InboxMessageRepository inbox = mock(InboxMessageRepository.class);
    final WindowBufferService buffer = mock(WindowBufferService.class);
    final LegSlaResolver sla = mock(LegSlaResolver.class);
    final TenantConfigService tenantConfigs = mock(TenantConfigService.class);
    static final TenantConfig DEFAULT_RULES = TenantConfig.empty().resolved(new BigDecimal("0.02"), Duration.ofSeconds(120));
    final MatchingEngineService service;

    MatchingTestKit() {
        when(tenantConfigs.get(any())).thenReturn(DEFAULT_RULES);
        when(pending.claim(any(), any())).thenReturn(1);
        when(sla.slaFor(any(), any(), any())).thenReturn(Duration.ofMinutes(5));
        service = new MatchingEngineService(repo, pending, groups, failures, inbox, buffer, tenantConfigs, sla,
                new SimpleMeterRegistry(), new ReconMetrics(new SimpleMeterRegistry()));
    }

    static TransactionEvent ev(String id, TransactionEventType type, String amount, String currency, Instant ts) {
        return new TransactionEvent(id, TENANT, ORDER, new MonetaryAmount(new BigDecimal(amount), currency), type, ts);
    }

    static TransactionEvent ev(String id, TransactionEventType type, String amount, Instant ts) {
        return ev(id, type, amount, "USD", ts);
    }

    static PendingLeg pendingLeg(String id, TransactionEventType type, String amount, Instant ts) {
        return PendingLeg.builder().transactionId(id).tenantId(TENANT).correlationKey(ORDER).legType(type.name())
                .amount(new BigDecimal(amount)).currency("USD").eventTimestamp(ts).expiresAt(ts.plusSeconds(300)).build();
    }

    static TransactionRecord record(String id, TransactionEventType type, String amount, String status, Instant ts) {
        return TransactionRecord.builder().id(id).tenantId(TENANT).orderId(ORDER).amount(new BigDecimal(amount))
                .currency("USD").type(type.name()).status(status).eventTimestamp(ts).build();
    }
}
