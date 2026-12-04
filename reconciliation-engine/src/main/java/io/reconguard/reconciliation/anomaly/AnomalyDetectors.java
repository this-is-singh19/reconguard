package io.reconguard.reconciliation.anomaly;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

/** G4.5: pure, framework-free detectors. Not thread-safe; callers synchronize per tenant. */
public final class AnomalyDetectors {

    private AnomalyDetectors() {
    }

    /** EWMA mean/variance z-score detector. The sample is scored against the state BEFORE it is folded in. */
    public static final class Ewma {
        private final double alpha;
        private final double zThreshold;
        private final int warmup;
        private double mean;
        private double variance;
        private int n;

        public Ewma(double alpha, double zThreshold, int warmup) {
            if (alpha <= 0 || alpha > 1) {
                throw new IllegalArgumentException("alpha must be in (0,1]");
            }
            this.alpha = alpha;
            this.zThreshold = zThreshold;
            this.warmup = warmup;
        }

        /** Returns the z-score when the sample is anomalous (|z| >= threshold, after warm-up), else null. */
        public Double observe(double x) {
            Double result = null;
            if (n >= warmup) {
                double sd = Math.sqrt(variance);
                // floor on the deviation so a perfectly flat history does not make any change infinite
                double z = (x - mean) / Math.max(sd, Math.max(1.0, Math.abs(mean) * 0.05));
                if (Math.abs(z) >= zThreshold) {
                    result = z;
                }
            }
            if (n == 0) {
                mean = x;
            } else {
                double diff = x - mean;
                double incr = alpha * diff;
                mean += incr;
                variance = (1 - alpha) * (variance + diff * incr);
            }
            n++;
            return result;
        }

        public double mean() {
            return mean;
        }
    }

    /** Mismatch-rate spike: current-window rate vs baseline rate. */
    public static boolean mismatchSpike(long total, long unmatched, double baselineRate, double factor,
                                        double minRate, long minVolume) {
        if (total < minVolume || total <= 0) {
            return false;
        }
        double rate = (double) unmatched / total;
        return rate >= minRate && rate >= baselineRate * factor;
    }

    /** Burst: more than {@code maxEvents} events inside a sliding {@code window}. */
    public static final class Burst {
        private final Duration window;
        private final int maxEvents;
        private final Deque<Instant> times = new ArrayDeque<>();

        public Burst(Duration window, int maxEvents) {
            this.window = window;
            this.maxEvents = maxEvents;
        }

        /** Returns the in-window count when it exceeds the limit, else -1. */
        public int observe(Instant now) {
            times.addLast(now);
            Instant cutoff = now.minus(window);
            while (!times.isEmpty() && times.peekFirst().isBefore(cutoff)) {
                times.removeFirst();
            }
            return times.size() > maxEvents ? times.size() : -1;
        }
    }

    /** Near-duplicate payments: same amount+currency from a different transaction id within a window. */
    public static final class NearDuplicate {
        private record Seen(String txId, String key, Instant at) {
        }

        private final Duration window;
        private final int maxRemembered;
        private final Deque<Seen> seen = new ArrayDeque<>();

        public NearDuplicate(Duration window, int maxRemembered) {
            this.window = window;
            this.maxRemembered = maxRemembered;
        }

        /** Returns the transaction id it duplicates, or null. */
        public String observe(String txId, BigDecimal amount, String currency, Instant at) {
            String key = amount.stripTrailingZeros().toPlainString() + " " + currency;
            Instant cutoff = at.minus(window);
            String dup = null;
            for (Iterator<Seen> it = seen.iterator(); it.hasNext(); ) {
                Seen s = it.next();
                if (s.at().isBefore(cutoff)) {
                    it.remove();
                } else if (dup == null && s.key().equals(key) && !s.txId().equals(txId)) {
                    dup = s.txId();
                }
            }
            seen.addLast(new Seen(txId, key, at));
            while (seen.size() > maxRemembered) {
                seen.removeFirst();
            }
            return dup;
        }
    }
}
