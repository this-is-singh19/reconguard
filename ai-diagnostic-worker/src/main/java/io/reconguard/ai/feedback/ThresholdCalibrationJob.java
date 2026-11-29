package io.reconguard.ai.feedback;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * G4.3: periodically derives proposed cut-offs per tenant from operator feedback and stores them in
 * threshold_proposals for an admin to review. It never changes a live threshold. AUTO_RESOLVED is held to a much
 * higher precision target than AUTO_CLASSIFIED because it is the tier that may act without a human.
 */
@Slf4j
@Component
public class ThresholdCalibrationJob {

    static final double CURRENT_AUTO_RESOLVED = 0.90;
    static final double CURRENT_AUTO_CLASSIFIED = 0.75;

    private final FeedbackStatsRepository repository;
    private final double autoResolvedTarget;
    private final double autoClassifiedTarget;
    private final int minSamples;

    public ThresholdCalibrationJob(FeedbackStatsRepository repository,
                                   @Value("${reconguard.ai.calibration.auto-resolved-target-precision:0.98}") double autoResolvedTarget,
                                   @Value("${reconguard.ai.calibration.auto-classified-target-precision:0.85}") double autoClassifiedTarget,
                                   @Value("${reconguard.ai.calibration.min-samples:20}") int minSamples) {
        this.repository = repository;
        this.autoResolvedTarget = autoResolvedTarget;
        this.autoClassifiedTarget = autoClassifiedTarget;
        this.minSamples = minSamples;
    }

    @Scheduled(cron = "${reconguard.ai.calibration.cron:0 30 3 * * *}")
    public void run() {
        for (String tenant : repository.tenantsWithFeedback()) {
            calibrate(tenant);
        }
    }

    /** Package-visible for tests. */
    void calibrate(String tenant) {
        List<ThresholdCalibrator.Sample> samples = repository.vectorSamples(tenant);
        propose(tenant, "AUTO_RESOLVED", CURRENT_AUTO_RESOLVED, samples, autoResolvedTarget);
        propose(tenant, "AUTO_CLASSIFIED", CURRENT_AUTO_CLASSIFIED, samples, autoClassifiedTarget);
    }

    private void propose(String tenant, String tier, double current, List<ThresholdCalibrator.Sample> samples, double target) {
        ThresholdCalibrator.propose(samples, target, minSamples).ifPresentOrElse(p -> {
            if (Math.abs(p.threshold() - current) < 0.005) {
                return;
            }
            repository.saveProposal(tenant, tier, current, p.threshold(), p.precision(), p.sampleSize());
            log.info("Calibration proposal tenant={} tier={} {} -> {} (precision {} over {} samples)",
                    tenant, tier, current, p.threshold(), p.precision(), p.sampleSize());
        }, () -> log.info("Calibration: no cut-off for tenant={} tier={} reaches precision {} with >= {} samples",
                tenant, tier, target, minSamples));
    }
}
