package io.reconguard.reconciliation.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** G5.7: entry point for producers. Never throws. */
@Component
public class NotificationPublisher {

    private static final Logger log = LoggerFactory.getLogger(NotificationPublisher.class);

    private final ApplicationEventPublisher events;

    public NotificationPublisher(ApplicationEventPublisher events) {
        this.events = events;
    }

    public void publish(NotificationEvent event) {
        try {
            events.publishEvent(event);
        } catch (RuntimeException e) {
            log.warn("Notification publish failed", e);
        }
    }
}
