package io.reconguard.reconciliation.notification;

import io.micrometer.core.instrument.MeterRegistry;
import io.reconguard.reconciliation.tenant.config.TenantConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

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

    @Autowired
    public NotificationDispatcher(TenantConfigService tenantConfig, List<NotificationChannel> channels,
                                  MeterRegistry registry) {
        this(tenantConfig, channels, registry, Executors.newVirtualThreadPerTaskExecutor());
    }

    NotificationDispatcher(TenantConfigService tenantConfig, List<NotificationChannel> channels,
                           MeterRegistry registry, Executor executor) {
        this.tenantConfig = tenantConfig;
        this.channels = channels;
        this.registry = registry;
        this.executor = executor;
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
        try {
            ch.send(event, cfg);
            count(ch, "sent");
        } catch (Exception e) {
            count(ch, "error");
            log.warn("Notification via {} failed for tenant {} ({})", ch.name(), event.tenantId(), event.kind(), e);
        }
    }

    private void count(NotificationChannel ch, String outcome) {
        registry.counter(METRIC, "channel", ch.name(), "outcome", outcome).increment();
    }
}
