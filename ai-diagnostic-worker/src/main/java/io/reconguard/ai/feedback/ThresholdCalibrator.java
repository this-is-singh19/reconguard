package io.reconguard.ai.feedback;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * G4.3: proposes a confidence cut-off from operator feedback. Given scored samples (accepted or not), it returns the
 * lowest cut-off whose population at or above it still reaches the target precision with enough samples behind it.
 * Pure function; nothing here applies a threshold.
 */
public final class ThresholdCalibrator {

    public record Sample(double score, boolean accepted) {
    }

    public record Proposal(double threshold, double precision, int sampleSize) {
    }

    private ThresholdCalibrator() {
    }

    public static Optional<Proposal> propose(List<Sample> samples, double targetPrecision, int minSamples) {
        List<Sample> sorted = samples.stream().sorted(Comparator.comparingDouble(Sample::score).reversed()).toList();
        Proposal best = null;
        int n = 0;
        int accepted = 0;
        for (int i = 0; i < sorted.size(); i++) {
            Sample s = sorted.get(i);
            n++;
            if (s.accepted()) {
                accepted++;
            }
            boolean lastOfScore = i + 1 == sorted.size() || sorted.get(i + 1).score() < s.score();
            if (lastOfScore && n >= minSamples && (double) accepted / n >= targetPrecision) {
                best = new Proposal(s.score(), (double) accepted / n, n);
            }
        }
        return Optional.ofNullable(best);
    }
}
