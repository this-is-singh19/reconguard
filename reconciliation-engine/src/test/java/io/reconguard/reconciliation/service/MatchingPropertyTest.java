package io.reconguard.reconciliation.service;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.domain.PendingLeg;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static io.reconguard.reconciliation.service.MatchingTestKit.ORDER;
import static io.reconguard.reconciliation.service.MatchingTestKit.T0;
import static io.reconguard.reconciliation.service.MatchingTestKit.TENANT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * G6.2: property-based matching invariants (default rules: 0.02 amount tolerance, 120s window, same currency,
 * opposite ORDER/PAYMENT types). A fresh mock kit is built per try; the pending counterpart is served by
 * {@code lockCounterparts} the way the repository would (opposite side only).
 */
class MatchingPropertyTest {

    @Provide
    Arbitrary<String> currencies() {
        return Arbitraries.of("USD", "EUR", "GBP");
    }

    @Provide
    Arbitrary<TransactionEventType> coreTypes() {
        return Arbitraries.of(TransactionEventType.ORDER, TransactionEventType.PAYMENT);
    }

    private static TransactionEventType opposite(TransactionEventType t) {
        return t == TransactionEventType.ORDER ? TransactionEventType.PAYMENT : TransactionEventType.ORDER;
    }

    private static String money(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }

    /** Reconciles an incoming leg against one pending leg; returns true if a 1:1 match was made. */
    private static boolean pairMatches(TransactionEventType pendingType, long pendingCents, String pendingCcy,
                                       Instant pendingTs, TransactionEventType incomingType, long incomingCents,
                                       String incomingCcy, Instant incomingTs) {
        MatchingTestKit kit = new MatchingTestKit();
        PendingLeg leg = PendingLeg.builder().transactionId("p").tenantId(TENANT).correlationKey(ORDER)
                .legType(pendingType.name()).amount(new BigDecimal(money(pendingCents))).currency(pendingCcy)
                .eventTimestamp(pendingTs).expiresAt(pendingTs.plusSeconds(300)).build();
        // The repository only returns the opposite side of the incoming leg.
        List<PendingLeg> served = pendingType == opposite(incomingType) ? List.of(leg) : List.of();
        when(kit.pending.lockCounterparts(eq(TENANT), eq(ORDER), any())).thenReturn(served);
        when(kit.repo.linkAndMatch(eq("p"), eq("i"), eq(TENANT), any(Instant.class))).thenReturn(1);

        TransactionEvent incoming = MatchingTestKit.ev("i", incomingType, money(incomingCents), incomingCcy, incomingTs);
        kit.service.reconcile(incoming);
        return mockingDetails(kit.repo).getInvocations().stream()
                .anyMatch(i -> i.getMethod().getName().equals("linkAndMatch"));
    }

    @Property
    void withinToleranceAndWindowAlwaysMatches(
            @ForAll("coreTypes") TransactionEventType type,
            @ForAll("currencies") String ccy,
            @ForAll @LongRange(min = 100, max = 100_000_000) long cents,
            @ForAll @IntRange(min = -2, max = 2) int diffCents,
            @ForAll @IntRange(min = -120, max = 120) int dtSec) {
        assertThat(pairMatches(opposite(type), cents, ccy, T0, type, cents + diffCents, ccy, T0.plusSeconds(dtSec)))
                .isTrue();
    }

    @Property
    void amountBeyondToleranceNeverPairs(
            @ForAll("coreTypes") TransactionEventType type,
            @ForAll("currencies") String ccy,
            @ForAll @LongRange(min = 100, max = 100_000_000) long cents,
            @ForAll @IntRange(min = 3, max = 100_000) int gap,
            @ForAll boolean negative,
            @ForAll @IntRange(min = -120, max = 120) int dtSec) {
        long other = negative ? cents - gap : cents + gap;
        assertThat(pairMatches(opposite(type), cents, ccy, T0, type, other, ccy, T0.plusSeconds(dtSec))).isFalse();
    }

    @Property
    void timeBeyondWindowNeverPairs(
            @ForAll("coreTypes") TransactionEventType type,
            @ForAll("currencies") String ccy,
            @ForAll @LongRange(min = 100, max = 100_000_000) long cents,
            @ForAll @IntRange(min = -2, max = 2) int diffCents,
            @ForAll @IntRange(min = 121, max = 100_000) int gapSec,
            @ForAll boolean negative) {
        Instant ts = T0.plusSeconds(negative ? -gapSec : gapSec);
        assertThat(pairMatches(opposite(type), cents, ccy, T0, type, cents + diffCents, ccy, ts)).isFalse();
    }

    @Property
    void currencyMismatchNeverPairs(
            @ForAll("coreTypes") TransactionEventType type,
            @ForAll @LongRange(min = 100, max = 100_000_000) long cents) {
        assertThat(pairMatches(opposite(type), cents, "USD", T0, type, cents, "EUR", T0)).isFalse();
    }

    @Property
    void sameTypeNeverPairs(
            @ForAll("coreTypes") TransactionEventType type,
            @ForAll("currencies") String ccy,
            @ForAll @LongRange(min = 100, max = 100_000_000) long cents) {
        assertThat(pairMatches(type, cents, ccy, T0, type, cents, ccy, T0)).isFalse();
    }

    /** Symmetry: whichever leg arrives second, the pair outcome is the same. */
    @Property
    void matchingIsSymmetricInArrivalOrder(
            @ForAll("currencies") String ccy,
            @ForAll @LongRange(min = 100, max = 1_000_000) long orderCents,
            @ForAll @LongRange(min = 100, max = 1_000_000) long paymentCents,
            @ForAll @IntRange(min = -300, max = 300) int dtSec) {
        Instant payTs = T0.plusSeconds(dtSec);
        boolean paymentSecond = pairMatches(TransactionEventType.ORDER, orderCents, ccy, T0,
                TransactionEventType.PAYMENT, paymentCents, ccy, payTs);
        boolean orderSecond = pairMatches(TransactionEventType.PAYMENT, paymentCents, ccy, payTs,
                TransactionEventType.ORDER, orderCents, ccy, T0);
        assertThat(paymentSecond).isEqualTo(orderSecond);
    }

    /** With no counterpart the leg is buffered, never dropped or matched. */
    @Property
    void unmatchedLegIsBuffered(
            @ForAll("coreTypes") TransactionEventType type,
            @ForAll @LongRange(min = 100, max = 1_000_000) long cents) {
        MatchingTestKit kit = new MatchingTestKit();
        kit.service.reconcile(MatchingTestKit.ev("i", type, money(cents), "USD", T0));
        verify(kit.buffer).bufferEvent(any());
        verify(kit.repo, never()).linkAndMatch(any(), any(), any(), any());
    }
}
