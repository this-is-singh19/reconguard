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

    public static final String MASK = "********";

    /** Copy safe to return from APIs: secret fully masked, Slack URL keeps only scheme and host. */
    public NotificationConfig masked() {
        return new NotificationConfig(maskUrl(slackWebhookUrl), emailTo, webhookUrl,
                webhookSecret == null || webhookSecret.isBlank() ? webhookSecret : MASK, kinds);
    }

    /**
     * For updates: a secret or Slack URL equal to what {@link #masked()} shows for the stored value is a round-tripped
     * placeholder, so the stored value is kept instead of being overwritten.
     */
    public NotificationConfig keepingStoredSecrets(NotificationConfig stored) {
        if (stored == null) {
            return this;
        }
        String secret = MASK.equals(webhookSecret) ? stored.webhookSecret : webhookSecret;
        String slack = slackWebhookUrl != null && slackWebhookUrl.equals(maskUrl(stored.slackWebhookUrl))
                && !slackWebhookUrl.equals(stored.slackWebhookUrl) ? stored.slackWebhookUrl : slackWebhookUrl;
        return new NotificationConfig(slack, emailTo, webhookUrl, secret, kinds);
    }

    static String maskUrl(String url) {
        if (url == null || url.isBlank()) {
            return url;
        }
        int scheme = url.indexOf("://");
        int slash = url.indexOf('/', scheme < 0 ? 0 : scheme + 3);
        return slash < 0 ? MASK : url.substring(0, slash + 1) + MASK;
    }

    @Override
    public String toString() {
        return "NotificationConfig[slackWebhookUrl=" + maskUrl(slackWebhookUrl) + ", emailTo=" + emailTo
                + ", webhookUrl=" + webhookUrl + ", webhookSecret=" + (webhookSecret == null ? null : MASK)
                + ", kinds=" + kinds + "]";
    }

    public boolean wants(NotificationEvent.Kind kind) {
        return kinds.isEmpty() || kinds.contains(kind);
    }
}
