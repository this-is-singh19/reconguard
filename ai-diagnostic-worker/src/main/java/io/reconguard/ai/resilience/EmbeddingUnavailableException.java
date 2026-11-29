package io.reconguard.ai.resilience;

/** G3.3: the embedding provider cannot serve this call now (circuit open, timeout, bulkhead full, or call failed). */
public class EmbeddingUnavailableException extends RuntimeException {

    public static final String REASON = "EMBEDDING_UNAVAILABLE";

    public EmbeddingUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
