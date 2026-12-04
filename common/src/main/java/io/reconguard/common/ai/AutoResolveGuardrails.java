package io.reconguard.common.ai;

import java.util.Locale;
import java.util.Set;

/**
 * G4.4: allow-list of safe, reversible actions that may be auto-applied. Everything else (FX adjustments, ledger
 * changes, refunds, any money-moving action) always needs human approval and is never auto-applied.
 * A known issue's {@code recommended_action} looks like {@code "TRIGGER_GATEWAY_RETRY: Execute API poll..."}; the part
 * before the colon is mapped to one of the allow-listed action types.
 */
public final class AutoResolveGuardrails {

    public static final String RETRY = "RETRY";
    public static final String EXTEND_WINDOW = "EXTEND_WINDOW";
    public static final String LINK_DUPLICATE = "LINK_DUPLICATE";
    public static final Set<String> ALLOWED_ACTIONS = Set.of(RETRY, EXTEND_WINDOW, LINK_DUPLICATE);

    private AutoResolveGuardrails() {
    }

    /** Allow-listed type for a recommended action, or null when the action is not on the allow-list. */
    public static String allowedType(String recommendedAction) {
        if (recommendedAction == null) {
            return null;
        }
        String head = recommendedAction.split(":", 2)[0].trim().toUpperCase(Locale.ROOT);
        if (head.isEmpty() || head.contains("FX") || head.contains("ADJUST") || head.contains("REFUND")
                || head.contains("CAPTURE") || head.contains("PAYOUT") || head.contains("LEDGER")) {
            return null; // money-moving or ledger-changing
        }
        if (ALLOWED_ACTIONS.contains(head)) {
            return head;
        }
        if (head.contains("RETRY")) {
            return RETRY;
        }
        if (head.contains("EXTEND") && head.contains("WINDOW")) {
            return EXTEND_WINDOW;
        }
        if (head.contains("DUPLICATE")) {
            return LINK_DUPLICATE;
        }
        return null;
    }

    public static boolean isSafe(String recommendedAction) {
        return allowedType(recommendedAction) != null;
    }
}
