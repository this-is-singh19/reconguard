package io.reconguard.ai.feedback;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FeedbackLoopTest {

    private static List<ThresholdCalibrator.Sample> samples(double score, int accepted, int rejected) {
        List<ThresholdCalibrator.Sample> list = new ArrayList<>();
        for (int i = 0; i < accepted; i++) list.add(new ThresholdCalibrator.Sample(score, true));
        for (int i = 0; i < rejected; i++) list.add(new ThresholdCalibrator.Sample(score, false));
        return list;
    }

    @Test
    void calibratorFindsLowestCutoffReachingTargetPrecision() {
        List<ThresholdCalibrator.Sample> all = new ArrayList<>();
        all.addAll(samples(0.95, 30, 0));
        all.addAll(samples(0.85, 20, 1));
        all.addAll(samples(0.80, 5, 15));

        var p = ThresholdCalibrator.propose(all, 0.95, 20).orElseThrow();
        assertThat(p.threshold()).isEqualTo(0.85);
        assertThat(p.precision()).isGreaterThanOrEqualTo(0.95);
        assertThat(p.sampleSize()).isEqualTo(51);
    }

    @Test
    void calibratorProposesNothingWithoutEnoughSamplesOrPrecision() {
        assertThat(ThresholdCalibrator.propose(samples(0.95, 5, 0), 0.9, 20)).isEmpty();
        assertThat(ThresholdCalibrator.propose(samples(0.95, 5, 25), 0.9, 20)).isEmpty();
    }

    @Test
    void jobStoresProposalOnlyWhenItDiffersFromCurrentCutoff() {
        FeedbackStatsRepository repo = mock(FeedbackStatsRepository.class);
        List<ThresholdCalibrator.Sample> all = new ArrayList<>();
        all.addAll(samples(0.95, 30, 0));
        all.addAll(samples(0.85, 20, 0));
        all.addAll(samples(0.70, 0, 20));
        when(repo.vectorSamples("t1")).thenReturn(all);

        new ThresholdCalibrationJob(repo, 0.98, 0.85, 20).calibrate("t1");

        verify(repo).saveProposal(eq("t1"), eq("AUTO_RESOLVED"), eq(0.90), eq(0.85), anyDouble(), anyInt());
        verify(repo).saveProposal(eq("t1"), eq("AUTO_CLASSIFIED"), eq(0.75), eq(0.85), anyDouble(), anyInt());
    }

    @Test
    void jobSkipsProposalEqualToCurrentCutoff() {
        FeedbackStatsRepository repo = mock(FeedbackStatsRepository.class);
        when(repo.vectorSamples("t1")).thenReturn(samples(0.90, 40, 0));

        new ThresholdCalibrationJob(repo, 0.98, 0.85, 20).calibrate("t1");

        verify(repo, never()).saveProposal(eq("t1"), eq("AUTO_RESOLVED"), anyDouble(), anyDouble(), anyDouble(), anyInt());
    }

    @Test
    void metricsExposeAcceptanceAndAutoResolvedPrecision() {
        FeedbackStatsRepository repo = mock(FeedbackStatsRepository.class);
        when(repo.tierStats()).thenReturn(List.of(
                new FeedbackStatsRepository.TierStat("t1", "AUTO_RESOLVED", 20, 19),
                new FeedbackStatsRepository.TierStat("t1", "AUTO_CLASSIFIED", 10, 6)));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        new FeedbackMetrics(repo, registry).refresh();

        assertThat(registry.get(FeedbackMetrics.AUTO_RESOLVED_PRECISION).tag("tenant", "t1").gauge().value())
                .isEqualTo(0.95);
        assertThat(registry.get(FeedbackMetrics.ACCEPTANCE).tag("tier", "AUTO_CLASSIFIED").gauge().value())
                .isEqualTo(0.6);
    }
}
