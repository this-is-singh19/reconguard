package io.reconguard.health;

import java.time.Duration;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("aiWorker")
public class AiWorkerHealthIndicator implements HealthIndicator {

    private final EmbeddingModel embeddingModel;
    private final long ttlNanos;
    private final String modelName;

    private Health cached;
    private long cachedAtNanos;

    public AiWorkerHealthIndicator(EmbeddingModel embeddingModel,
                                   @Value("${reconguard.ai.health.cache-ttl:30s}") Duration cacheTtl,
                                   @Value("${spring.ai.ollama.embedding.options.model:nomic-embed-text}") String modelName) {
        this.embeddingModel = embeddingModel;
        this.modelName = modelName;
        this.ttlNanos = cacheTtl.toNanos();
    }

    @Override
    public synchronized Health health() {
        long now = System.nanoTime();
        if (cached != null && now - cachedAtNanos < ttlNanos) {
            return cached;
        }
        cached = check();
        cachedAtNanos = now;
        return cached;
    }

    private Health check() {
        try {
            // Send a ping embedding to check if Ollama is accessible
            float[] result = embeddingModel.embed("health check");
            if (result != null && result.length > 0) {
                return Health.up()
                        .withDetail("ollamaModel", modelName)
                        .withDetail("vectorDimensions", result.length)
                        .build();
            }
            return Health.down().withDetail("reason", "Received empty response from Ollama").build();
        } catch (Exception e) {
            return Health.down(e).withDetail("reason", "Failed to connect to Ollama embedding service").build();
        }
    }
}
