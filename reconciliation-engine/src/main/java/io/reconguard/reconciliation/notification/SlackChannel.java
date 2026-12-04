package io.reconguard.reconciliation.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class SlackChannel implements NotificationChannel {

    private final HttpPoster http;
    private final ObjectMapper json = new ObjectMapper();

    public SlackChannel(HttpPoster http) {
        this.http = http;
    }

    @Override public String name() { return "slack"; }

    @Override public boolean enabledFor(NotificationConfig c) {
        return c.slackWebhookUrl() != null && !c.slackWebhookUrl().isBlank();
    }

    @Override
    public void send(NotificationEvent e, NotificationConfig c) throws Exception {
        String text = "*[" + e.severity() + "] " + e.title() + "* (" + e.tenantId() + ")\n" + e.message();
        http.post(c.slackWebhookUrl(), json.writeValueAsString(Map.of("text", text)), Map.of());
    }
}
