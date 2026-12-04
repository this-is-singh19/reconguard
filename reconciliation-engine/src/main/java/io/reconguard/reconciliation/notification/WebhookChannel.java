package io.reconguard.reconciliation.notification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;

/** Outbound webhook; body is signed with HMAC-SHA256 of the secret in {@code X-Signature} (sha256=hex). */
@Component
public class WebhookChannel implements NotificationChannel {

    public static final String SIGNATURE_HEADER = "X-Signature";

    private final HttpPoster http;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public WebhookChannel(HttpPoster http) {
        this.http = http;
    }

    @Override public String name() { return "webhook"; }

    @Override public boolean enabledFor(NotificationConfig c) {
        return c.webhookUrl() != null && !c.webhookUrl().isBlank();
    }

    @Override
    public void send(NotificationEvent e, NotificationConfig c) throws Exception {
        String body = json.writeValueAsString(e);
        Map<String, String> headers = c.webhookSecret() == null || c.webhookSecret().isBlank()
                ? Map.of() : Map.of(SIGNATURE_HEADER, "sha256=" + sign(c.webhookSecret(), body));
        http.post(c.webhookUrl(), body, headers);
    }

    static String sign(String secret, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }
}
