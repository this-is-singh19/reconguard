package io.reconguard.ai.dto;

public interface VectorMatchProjection {
    String getIssueId();
    String getPatternName();
    String getCategory();
    String getDescription();
    String getRecommendedAction();
    Double getSimilarity();

    /** G1.9: per-issue override of the AUTO_CLASSIFIED cutoff; null or non-positive means "use the default". */
    default Double getConfidenceThreshold() {
        return null;
    }
}