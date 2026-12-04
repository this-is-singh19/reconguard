package io.reconguard.simulator;

/** Traffic shapes the simulator can emit. Weights are relative, see {@link SimulatorConfig}. */
public enum Scenario {
    MATCHED_PAIR,
    LATE_PAYMENT,
    DUPLICATE,
    REORDERED,
    AMOUNT_DRIFT,
    MISSING_LEG,
    FX_VARIANCE,
    MALFORMED
}
