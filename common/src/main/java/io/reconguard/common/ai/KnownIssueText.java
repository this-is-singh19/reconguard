package io.reconguard.common.ai;

/** Shared by the AI worker (bootstrap, embedding) and the engine (known-issue create) so both embed identical text. */
public final class KnownIssueText {

    private KnownIssueText() {
    }

    /** Text that represents an issue for embedding: pattern name followed by its description. */
    public static String embeddingText(String patternName, String description) {
        return patternName + ". " + description;
    }
}
