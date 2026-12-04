package io.reconguard.ingestion.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * G5.1 replay protection and rotation admin settings ({@code reconguard.webhook.*}).
 * When {@code requireTimestamp} is true the signature must cover {@code timestamp.body} and the timestamp must be
 * within {@code toleranceSeconds}. When false, a request without {@code X-Timestamp} falls back to the legacy
 * body-only signature (migration mode); a request that does send the header is always checked.
 * The rotation endpoint is disabled unless {@code adminToken} is set.
 */
@ConfigurationProperties(prefix = "reconguard.webhook")
public record WebhookReplayProperties(
        @DefaultValue("false") boolean requireTimestamp,
        @DefaultValue("300") long toleranceSeconds,
        @DefaultValue("") String adminToken) {

    public static WebhookReplayProperties defaults() {
        return new WebhookReplayProperties(false, 300, "");
    }
}
