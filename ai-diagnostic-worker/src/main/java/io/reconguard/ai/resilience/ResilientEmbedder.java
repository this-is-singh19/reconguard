package io.reconguard.ai.resilience;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.reconguard.ai.service.EmbeddingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * G3.3: timeout + circuit breaker + bulkhead around {@link EmbeddingService#embed(String)}.
 * Any failure (including an open circuit) surfaces as {@link EmbeddingUnavailableException} so the consumer can
 * park the failure for re-classification instead of retrying while the provider is down.
 * Order, outermost first: bulkhead, circuit breaker, time limiter.
 */
@Component
public class ResilientEmbedder {

    private final EmbeddingService delegate;
    private final CircuitBreaker circuitBreaker;
    private final Bulkhead bulkhead;
    private final TimeLimiter timeLimiter;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @Autowired
    public ResilientEmbedder(EmbeddingService delegate, MeterRegistry registry,
                             @Value("${reconguard.ai.embedding.resilience.timeout:5s}") Duration timeout,
                             @Value("${reconguard.ai.embedding.resilience.failure-rate-threshold:50}") float failureRate,
                             @Value("${reconguard.ai.embedding.resilience.minimum-calls:5}") int minimumCalls,
                             @Value("${reconguard.ai.embedding.resilience.open-duration:30s}") Duration openDuration,
                             @Value("${reconguard.ai.embedding.resilience.max-concurrent:8}") int maxConcurrent) {
        this.delegate = delegate;
        this.circuitBreaker = CircuitBreaker.of("embedding", CircuitBreakerConfig.custom()
                .failureRateThreshold(failureRate)
                .slidingWindowSize(Math.max(minimumCalls, 10))
                .minimumNumberOfCalls(minimumCalls)
                .waitDurationInOpenState(openDuration)
                .permittedNumberOfCallsInHalfOpenState(2)
                .build());
        this.bulkhead = Bulkhead.of("embedding", BulkheadConfig.custom()
                .maxConcurrentCalls(maxConcurrent)
                .maxWaitDuration(Duration.ZERO)
                .build());
        this.timeLimiter = TimeLimiter.of(TimeLimiterConfig.custom()
                .timeoutDuration(timeout).cancelRunningFuture(true).build());
        if (registry != null) {
            Gauge.builder("reconguard.ai.embedding.circuit.state", circuitBreaker,
                            cb -> switch (cb.getState()) {
                                case CLOSED, DISABLED, METRICS_ONLY -> 0;
                                case OPEN, FORCED_OPEN -> 1;
                                case HALF_OPEN -> 2;
                            })
                    .description("Embedding circuit breaker: 0 closed, 1 open, 2 half-open")
                    .register(registry);
        }
    }

    /** Direct, unprotected call (used by tests and by callers that built the consumer without resilience). */
    public static ResilientEmbedder passthrough(EmbeddingService delegate) {
        return new ResilientEmbedder(delegate, null, Duration.ofSeconds(30), 100f, 1000, Duration.ofSeconds(1), 1000);
    }

    public float[] embed(String text) {
        // The call runs on another (virtual) thread: carry the MDC ids over so logs stay correlated.
        java.util.Map<String, String> mdc = org.slf4j.MDC.getCopyOfContextMap();
        Callable<float[]> timed = () -> timeLimiter.executeFutureSupplier(() -> executor.submit(() -> {
            if (mdc != null) {
                org.slf4j.MDC.setContextMap(mdc);
            }
            try {
                return delegate.embed(text);
            } finally {
                org.slf4j.MDC.clear();
            }
        }));
        Callable<float[]> guarded = Bulkhead.decorateCallable(bulkhead,
                CircuitBreaker.decorateCallable(circuitBreaker, timed));
        try {
            return guarded.call();
        } catch (Exception e) {
            throw new EmbeddingUnavailableException(
                    "Embedding unavailable: " + e.getClass().getSimpleName(), e);
        }
    }

    public boolean isOpen() {
        return circuitBreaker.getState() == CircuitBreaker.State.OPEN
                || circuitBreaker.getState() == CircuitBreaker.State.FORCED_OPEN;
    }

    public String modelName() {
        return delegate.modelName();
    }
}
