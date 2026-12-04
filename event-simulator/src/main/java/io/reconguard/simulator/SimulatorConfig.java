package io.reconguard.simulator;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public record SimulatorConfig(long seed, List<String> tenants, int groups, double ratePerSecond,
                              Instant baseTime, Map<Scenario, Integer> weights) {

    public static Map<Scenario, Integer> defaultWeights() {
        Map<Scenario, Integer> w = new EnumMap<>(Scenario.class);
        w.put(Scenario.MATCHED_PAIR, 60);
        w.put(Scenario.LATE_PAYMENT, 8);
        w.put(Scenario.DUPLICATE, 8);
        w.put(Scenario.REORDERED, 8);
        w.put(Scenario.AMOUNT_DRIFT, 5);
        w.put(Scenario.MISSING_LEG, 5);
        w.put(Scenario.FX_VARIANCE, 4);
        w.put(Scenario.MALFORMED, 2);
        return w;
    }

    public SimulatorConfig {
        if (tenants == null || tenants.isEmpty()) throw new IllegalArgumentException("at least one tenant required");
        if (groups < 0) throw new IllegalArgumentException("groups must be >= 0");
        if (weights == null || weights.values().stream().mapToInt(Integer::intValue).sum() <= 0)
            throw new IllegalArgumentException("weights must sum to > 0");
        if (baseTime == null) throw new IllegalArgumentException("baseTime required");
    }
}
