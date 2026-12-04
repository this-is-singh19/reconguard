package io.reconguard.reconciliation.notification;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.reconguard.reconciliation.anomaly.AnomalyDetectionService;
import io.reconguard.reconciliation.anomaly.AnomalyEvent;
import io.reconguard.reconciliation.audit.AuditService;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import io.reconguard.reconciliation.tenant.config.TenantConfigService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class NotificationTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private static NotificationEvent ev(NotificationEvent.Kind k) {
        return new NotificationEvent("t1", k, "HIGH", "title", "msg", NOW);
    }

    private static TenantConfigService cfgFor(NotificationConfig n) {
        TenantConfigService svc = mock(TenantConfigService.class);
        TenantConfig tc = new TenantConfig(null, null, null, null, null, n);
        when(svc.get("t1")).thenReturn(tc);
        return svc;
    }

    @Test
    void webhookSignsBodyWithHmac() throws Exception {
        HttpPoster http = mock(HttpPoster.class);
        var cfg = new NotificationConfig(null, null, "http://x/hook", "s3cret", null);
        new WebhookChannel(http).send(ev(NotificationEvent.Kind.ANOMALY), cfg);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String, String>> headers = ArgumentCaptor.forClass(Map.class);
        verify(http).post(eq("http://x/hook"), body.capture(), headers.capture());
        assertThat(headers.getValue().get("X-Signature"))
                .isEqualTo("sha256=" + WebhookChannel.sign("s3cret", body.getValue()));
        assertThat(body.getValue()).contains("\"tenantId\":\"t1\"").contains("ANOMALY");
    }

    @Test
    void slackAndEmailEnabledOnlyWhenConfigured() throws Exception {
        HttpPoster http = mock(HttpPoster.class);
        EmailTransport mail = mock(EmailTransport.class);
        var cfg = new NotificationConfig("http://slack", List.of("a@b.c"), null, null, null);
        var slack = new SlackChannel(http);
        var email = new EmailChannel(mail);
        assertThat(slack.enabledFor(cfg)).isTrue();
        assertThat(email.enabledFor(cfg)).isTrue();
        assertThat(new WebhookChannel(http).enabledFor(cfg)).isFalse();
        assertThat(slack.enabledFor(new NotificationConfig(null, null, null, null, null))).isFalse();
        slack.send(ev(NotificationEvent.Kind.NEEDS_REVIEW), cfg);
        email.send(ev(NotificationEvent.Kind.NEEDS_REVIEW), cfg);
        verify(http).post(eq("http://slack"), contains("text"), anyMap());
        verify(mail).send(eq(List.of("a@b.c")), contains("title"), eq("msg"));
    }

    @Test
    void dispatcherRoutesByKindAndIsolatesFailures() throws Exception {
        NotificationChannel bad = mock(NotificationChannel.class);
        NotificationChannel good = mock(NotificationChannel.class);
        when(bad.name()).thenReturn("bad");
        when(good.name()).thenReturn("good");
        when(bad.enabledFor(any())).thenReturn(true);
        when(good.enabledFor(any())).thenReturn(true);
        doThrow(new RuntimeException("boom")).when(bad).send(any(), any());
        var reg = new SimpleMeterRegistry();
        var cfg = new NotificationConfig("u", null, null, null, Set.of(NotificationEvent.Kind.ANOMALY));
        var d = new NotificationDispatcher(cfgFor(cfg), List.of(bad, good), reg, Runnable::run);

        d.onEvent(ev(NotificationEvent.Kind.DLQ_GROWTH)); // filtered out
        verify(good, never()).send(any(), any());

        d.onEvent(ev(NotificationEvent.Kind.ANOMALY));
        verify(good).send(any(), any());
        assertThat(reg.counter(NotificationDispatcher.METRIC, "channel", "bad", "outcome", "error").count()).isEqualTo(1);
        assertThat(reg.counter(NotificationDispatcher.METRIC, "channel", "good", "outcome", "sent").count()).isEqualTo(1);
    }

    @Test
    void dispatcherIgnoresTenantWithoutNotificationConfig() throws Exception {
        NotificationChannel ch = mock(NotificationChannel.class);
        var d = new NotificationDispatcher(cfgFor(null), List.of(ch), new SimpleMeterRegistry(), Runnable::run);
        d.onEvent(ev(NotificationEvent.Kind.ANOMALY));
        verify(ch, never()).send(any(), any());
    }

    @Test
    void anomalyIsPublishedAsNotification() {
        NotificationPublisher pub = mock(NotificationPublisher.class);
        var svc = new AnomalyDetectionService(mock(JdbcTemplate.class), mock(AuditService.class),
                new SimpleMeterRegistry(), pub);
        svc.record(new AnomalyEvent("t1", AnomalyEvent.Kind.BURST, AnomalyEvent.Severity.MEDIUM, 1, "d", NOW));
        ArgumentCaptor<NotificationEvent> c = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(pub).publish(c.capture());
        assertThat(c.getValue().kind()).isEqualTo(NotificationEvent.Kind.ANOMALY);
        assertThat(c.getValue().tenantId()).isEqualTo("t1");
    }

    @Test
    void watcherNotifiesNeedsReviewAndDlqOverThreshold() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        NotificationPublisher pub = mock(NotificationPublisher.class);
        when(jdbc.queryForList(contains("resolution_suggestions"), any(Object[].class)))
                .thenReturn(List.of(Map.of("tenant_id", "t1", "n", 2L)));
        when(jdbc.queryForList(contains("dead_letter_events"), any(Object[].class)))
                .thenReturn(List.of(Map.of("tenant_id", "t1", "n", 7L), Map.of("tenant_id", "t2", "n", 1L)));
        var w = new NotificationWatcher(jdbc, pub, 5, Clock.fixed(NOW, ZoneOffset.UTC));
        w.poll();
        ArgumentCaptor<NotificationEvent> c = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(pub, times(2)).publish(c.capture());
        assertThat(c.getAllValues()).extracting(NotificationEvent::kind)
                .containsExactly(NotificationEvent.Kind.NEEDS_REVIEW, NotificationEvent.Kind.DLQ_GROWTH);
    }
}
