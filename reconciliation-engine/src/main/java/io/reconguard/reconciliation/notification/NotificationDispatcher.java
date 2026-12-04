package io.reconguard.reconciliation.notification;

import io.micrometer.core.instrument.MeterRegistry;
import io.reconguard.reconciliation.tenant.config.TenantConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * G5.7: routes a {@link NotificationEvent} to the channels the tenant enabled. Delivery is asynchronous (virtual
 * threads) and each channel is isolated: a failing channel is logged and counted, never propagated.
 */
@Component
public class NotificationDispatcher {

    public static final String METRIC = "reconguard.notifications";
    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    private final TenantConfigService tenantConfig;
    private final List<NotificationChannel> channels;
    private final MeterRegistry registry;
    private final Executor executor;

    private final NotificationRetryPolicy retry;
    private final NotificationRetryPolicy.Sleeper sleeper;

    @Autowired
    public NotificationDispatcher(TenantConfigService tenantConfig, List<NotificationChannel> channels,
                                  MeterRegistry registry,
                                  @Value("${reconguard.notifications.retry.max-attempts:3}") int maxAttempts,
                                  @Value("${reconguard.notifications.retry.initial-backoff-ms:500}") long initialBackoffMs,
                                  @Value("${reconguard.notifications.retry.multiplier:2.0}") double multiplier,
                                  @Value("${reconguard.notifications.retry.max-backoff-ms:10000}") long maxBackoffMs) {
        this(tenantConfig, channels, registry, Executors.newVirtualThreadPerTaskExecutor(),
                new NotificationRetryPolicy(maxAttempts, Duration.ofMillis(initialBackoffMs), multiplier,
                        Duration.ofMillis(maxBackoffMs)),
                d -> Thread.sleep(d));
    }

    /** No retries. */
    NotificationDispatcher(TenantConfigService tenantConfig, List<NotificationChannel> channels,
                           MeterRegistry registry, Executor executor) {
        this(tenantConfig, channels, registry, executor, NotificationRetryPolicy.NONE, d -> { });
    }

    NotificationDispatcher(TenantConfigService tenantConfig, List<NotificationChannel> channels,
                           MeterRegistry registry, Executor executor, NotificationRetryPolicy retry,
                           NotificationRetryPolicy.Sleeper sleeper) {
        this.tenantConfig = tenantConfig;
        this.channels = channels;
        this.registry = registry;
        this.executor = executor;
        this.retry = retry;
        this.sleeper = sleeper;
    }

    @EventListener
    public void onEvent(NotificationEvent event) {
        NotificationConfig cfg;
        try {
            cfg = tenantConfig.get(event.tenantId()).notifications();
        } catch (RuntimeException e) {
            log.warn("Notification routing lookup failed for tenant {}", event.tenantId(), e);
            return;
        }
        if (cfg == null || !cfg.wants(event.kind())) {
            return;
        }
        for (NotificationChannel ch : channels) {
            if (!ch.enabledFor(cfg)) {
                continue;
            }
            try {
                executor.execute(() -> deliver(ch, event, cfg));
            } catch (RuntimeException e) {
                count(ch, "error");
                log.warn("Could not schedule {} notification", ch.name(), e);
            }
        }
    }

    private void deliver(NotificationChannel ch, NotificationEvent event, NotificationConfig cfg) {
        for (int attempt = 1; ; attempt++) {
            try {
                ch.send(event, cfg);
                count(ch, "sent");
                return;
            } catch (Exception e) {
                if (attempt >= retry.maxAttempts()) {
                    count(ch, "error");
                    log.warn("Notification via {} failed for tenant {} ({}) after {} attempt(s)", ch.name(),
                            event.tenantId(), event.kind(), attempt, e);
                    return;
                }
                count(ch, "retry");
                log.debug("Notification via {} attempt {} failed, retrying", ch.name(), attempt, e);
                try {
                    sleeper.sleep(retry.delayBeforeRetry(attempt));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    count(ch, "error");
                    return;
                }
            }
        }
    }

    private void count(NotificationChannel ch, String outcome) {
        registry.counter(METRIC, "channel", ch.name(), "outcome", outcome).increment();
    }
}
