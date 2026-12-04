package io.reconguard.reconciliation.notification;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Set;

/**
 * G5.7: per-tenant routing, stored under {@code notifications} in tenants.config. A null channel setting means that
 * channel is off. {@code kinds} null or empty means all kinds.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record NotificationConfig(
        String slackWebhookUrl,
        List<String> emailTo,
        String webhookUrl,
        String webhookSecret,
        Set<NotificationEvent.Kind> kinds
) {

    public NotificationConfig {
        emailTo = emailTo == null ? List.of() : List.copyOf(emailTo);
        kinds = kinds == null ? Set.of() : Set.copyOf(kinds);
    }

    public boolean wants(NotificationEvent.Kind kind) {
        return kinds.isEmpty() || kinds.contains(kind);
    }
}
