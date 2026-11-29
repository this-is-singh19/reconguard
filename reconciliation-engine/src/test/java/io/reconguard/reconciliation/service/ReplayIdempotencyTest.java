package io.reconguard.reconciliation.service;

import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.domain.InboxMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static io.reconguard.reconciliation.service.MatchingTestKit.T0;
import static io.reconguard.reconciliation.service.MatchingTestKit.TENANT;
import static io.reconguard.reconciliation.service.MatchingTestKit.ev;
import static io.reconguard.reconciliation.service.MatchingTestKit.record;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** G2.5: a replayed message changes nothing when it was already processed or the leg is terminal. */
class ReplayIdempotencyTest {

    private MatchingTestKit kit;

    @BeforeEach
    void setUp() {
        kit = new MatchingTestKit();
    }

    private static TransactionEvent replayed(TransactionEvent e, String replayId) {
        return e.withMessageId("replay:" + replayId + ":" + e.transactionId());
    }

    @Test
    void sameReplayIdTwiceIsDroppedByTheInbox() {
        TransactionEvent e = replayed(ev("a", TransactionEventType.ORDER, "10.00", T0), "r1");
        when(kit.inbox.existsById(new InboxMessage.Key(TENANT, "replay:r1:a"))).thenReturn(true);

        kit.service.reconcile(e);

        verify(kit.repo, never()).save(any());
        verify(kit.buffer, never()).bufferEvent(any());
        verify(kit.pending, never()).save(any());
    }

    @Test
    void replayingAMatchedLegWithANewReplayIdNeverResetsIt() {
        when(kit.repo.findById("a")).thenReturn(Optional.of(record("a", TransactionEventType.ORDER, "10.00", "MATCHED", T0)));

        kit.service.reconcile(replayed(ev("a", TransactionEventType.ORDER, "10.00", T0), "r2"));

        verify(kit.repo, never()).save(any());
        verify(kit.inbox, never()).save(any());
    }

    @Test
    void replayedReopenedLegFindsItsPendingCounterpartAndMatches() {
        // leg "p" was FAILED, reopened by the replay (now UNRESOLVED) and republished; counterpart "o" is pending
        when(kit.repo.findById("p")).thenReturn(Optional.of(record("p", TransactionEventType.PAYMENT, "10.00", "UNRESOLVED", T0)));
        when(kit.pending.lockCounterparts(any(), any(), any()))
                .thenReturn(java.util.List.of(MatchingTestKit.pendingLeg("o", TransactionEventType.ORDER, "10.00", T0)));
        when(kit.repo.linkAndMatch(any(), any(), any(), any())).thenReturn(1);

        kit.service.reconcile(replayed(ev("p", TransactionEventType.PAYMENT, "10.00", T0), "r3"));

        verify(kit.repo).linkAndMatch(any(), any(), any(), any());
    }
}
