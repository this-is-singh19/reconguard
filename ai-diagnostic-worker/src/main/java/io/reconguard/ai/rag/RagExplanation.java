package io.reconguard.ai.rag;

/** Validated, advisory-only explanation. Never read by the status / auto_applied logic. */
public record RagExplanation(String explanation, String action, double confidence) {
}
