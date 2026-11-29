package io.reconguard.ai.service;

import io.reconguard.common.event.TransactionFailureEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * G4.1 stage 1: deterministic rules evaluated before any embedding is computed. A hit is cheap, explainable and
 * independent of the embedding provider. Rules only ever yield a classification (never AUTO_RESOLVED, see G4.4).
 */
@Component
public class RuleBasedClassifier {

    /** Outcome of a matching rule. {@code issueId} references a seeded known_issues row, or null when none fits. */
    public record RuleResult(String rule, String category, String issueId, String reasoning, String action) {
    }

    private static final Set<String> ZERO_DECIMAL = Set.of("JPY", "KRW", "VND", "CLP", "ISK", "UGX", "PYG", "XAF", "XOF", "XPF", "RWF", "DJF", "GNF", "KMF", "VUV");

    private final Set<String> asyncGateways;

    public RuleBasedClassifier(@Value("${reconguard.ai.rules.async-gateways:sepa,ach,bank_transfer,wire,sofort}") String asyncGateways) {
        this.asyncGateways = Arrays.stream(asyncGateways.split(","))
                .map(s -> s.trim().toLowerCase(Locale.ROOT)).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    public Optional<RuleResult> classify(TransactionFailureEvent e) {
        if (e == null) {
            return Optional.empty();
        }
        String text = ((e.failureReason() == null ? "" : e.failureReason()) + " "
                + (e.errorCode() == null ? "" : e.errorCode())).toLowerCase(Locale.ROOT);

        if (text.contains("duplicate") || text.contains("idempotency")) {
            return Optional.of(new RuleResult("DUPLICATE", "DUPLICATE_TX", "ISSUE-011",
                    "Rule DUPLICATE: failure text reports a duplicate / idempotency collision.",
                    "Suppress duplicate event using primary idempotency key."));
        }
        if (e.currency() != null && ZERO_DECIMAL.contains(e.currency().toUpperCase(Locale.ROOT))
                && e.amount() != null && e.amount().stripTrailingZeros().scale() > 0) {
            return Optional.of(new RuleResult("ZERO_DECIMAL_MISMATCH", "AMOUNT_MISMATCH", null,
                    "Rule ZERO_DECIMAL_MISMATCH: " + e.currency().toUpperCase(Locale.ROOT)
                            + " has no minor unit but the amount carries decimals (likely a x100 scaling error upstream).",
                    "Check minor-unit scaling of the " + e.currency().toUpperCase(Locale.ROOT) + " leg at the gateway."));
        }
        if (text.contains("refund") && (text.contains("settle") || text.contains("before"))) {
            return Optional.of(new RuleResult("REFUND_BEFORE_SETTLEMENT", "RACE_CONDITION", "ISSUE-018",
                    "Rule REFUND_BEFORE_SETTLEMENT: refund seen before the original charge settled.",
                    "Link refund event to the un-settled capture record."));
        }
        if (text.contains("fx") || text.contains("exchange rate") || text.contains("currency mismatch") || text.contains("rate drift")) {
            return Optional.of(new RuleResult("FX_DRIFT", "FX_DRIFT", "ISSUE-001",
                    "Rule FX_DRIFT: failure text points at an exchange-rate / currency difference.",
                    "Re-evaluate both legs with the rate effective at settlement time."));
        }
        boolean unmatched = text.contains("unmatched") || text.contains("missing pair");
        if (unmatched && e.gateway() != null && asyncGateways.contains(e.gateway().trim().toLowerCase(Locale.ROOT))) {
            return Optional.of(new RuleResult("SETTLEMENT_LAG", "TIMING_DELAY", "ISSUE-002",
                    "Rule SETTLEMENT_LAG: counterpart leg missing on asynchronous gateway '" + e.gateway() + "'.",
                    "Hold in pending state and re-check after the gateway's settlement window."));
        }
        return Optional.empty();
    }
}
