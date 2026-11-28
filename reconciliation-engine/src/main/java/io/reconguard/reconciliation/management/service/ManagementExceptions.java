package io.reconguard.reconciliation.management.service;

/** Domain errors of the management API; mapped to problem+json by ManagementProblemAdvice (D3). */
public final class ManagementExceptions {

    private ManagementExceptions() {
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String message) {
            super(message);
        }
    }

    public static class ConflictException extends RuntimeException {
        public ConflictException(String message) {
            super(message);
        }
    }

    /** The embedding backend (Ollama) is unreachable or returned something unusable. */
    public static class EmbeddingUnavailableException extends RuntimeException {
        public EmbeddingUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
