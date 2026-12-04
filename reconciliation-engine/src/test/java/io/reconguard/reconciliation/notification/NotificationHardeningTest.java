package io.reconguard.reconciliation.notification;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.reconguard.reconciliation.tenant.config.TenantConfig;
import io.reconguard.reconciliation.tenant.config.TenantConfigService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class NotificationHardeningTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:10:00Z");
    private static final NotificationEvent EV =
            new NotificationEvent("t1", NotificationEvent.Kind.ANOMALY, "HIGH", "t", "m", NOW);

    private static TenantConfigService cfgSvc(NotificationConfig n) {
        TenantConfigService svc = mock(TenantConfigService.class);
        when(svc.get("t1")).thenReturn(new TenantConfig(null, null, null, null, null, n));
        return svc;
    }

    private static final NotificationRetryPolicy POLICY =
            new NotificationRetryPolicy(4, Duration.ofMillis(100), 2.0, Duration.ofMillis(300));

    @Test
    void retriesWithBoundedExponentialBackoffThenSucceeds() throws Exception {
        NotificationChannel ch = mock(NotificationChannel.class);
        when(ch.name()).thenReturn("c");
        when(ch.enabledFor(any())).thenReturn(true);
        doThrow(new java.io.IOException("1")).doThrow(new java.io.IOException("2")).doNothing().when(ch).send(any(), any());
        List<Duration> sleeps = new ArrayList<>();
        var reg = new SimpleMeterRegistry();
        var d = new NotificationDispatcher(cfgSvc(new NotificationConfig("u", null, null, null, null)), List.of(ch),
                reg, Runnable::run, POLICY, sleeps::add);
        d.onEvent(EV);
        verify(ch, times(3)).send(any(), any());
        assertThat(sleeps).containsExactly(Duration.ofMillis(100), Duration.ofMillis(200));
        assertThat(reg.counter(NotificationDispatcher.METRIC, "channel", "c", "outcome", "sent").count()).isEqualTo(1);
        assertThat(reg.counter(NotificationDispatcher.METRIC, "channel", "c", "outcome", "retry").count()).isEqualTo(2);
    }

    @Test
    void givesUpAfterMaxAttemptsAndCapsBackoff() throws Exception {
        NotificationChannel ch = mock(NotificationChannel.class);
        when(ch.name()).thenReturn("c");
        when(ch.enabledFor(any())).thenReturn(true);
        doThrow(new java.io.IOException("down")).when(ch).send(any(), any());
        List<Duration> sleeps = new ArrayList<>();
        var reg = new SimpleMeterRegistry();
        var d = new NotificationDispatcher(cfgSvc(new NotificationConfig("u", null, null, null, null)), List.of(ch),
                reg, Runnable::run, POLICY, sleeps::add);
        d.onEvent(EV);
        verify(ch, times(4)).send(any(), any());
        assertThat(sleeps).containsExactly(Duration.ofMillis(100), Duration.ofMillis(200), Duration.ofMillis(300));
        assertThat(reg.counter(NotificationDispatcher.METRIC, "channel", "c", "outcome", "error").count()).isEqualTo(1);
    }

    @Test
    void masksSecretsButKeepsThemWhenPlaceholderIsSentBack() {
        var stored = new NotificationConfig("https://hooks.slack.com/services/T0/B0/XYZ", List.of(), "http://h",
                "s3cret", null);
        var shown = stored.masked();
        assertThat(shown.webhookSecret()).isEqualTo(NotificationConfig.MASK);
        assertThat(shown.slackWebhookUrl()).isEqualTo("https://hooks.slack.com/********").doesNotContain("XYZ");
        assertThat(stored.toString()).doesNotContain("s3cret").doesNotContain("XYZ");

        var update = shown.keepingStoredSecrets(stored);
        assertThat(update.webhookSecret()).isEqualTo("s3cret");
        assertThat(update.slackWebhookUrl()).isEqualTo(stored.slackWebhookUrl());

        var changed = new NotificationConfig("https://new/hook", List.of(), "http://h", "newsecret", null)
                .keepingStoredSecrets(stored);
        assertThat(changed.webhookSecret()).isEqualTo("newsecret");
        assertThat(changed.slackWebhookUrl()).isEqualTo("https://new/hook");
    }

    @Test
    void tenantConfigMaskingAndMerge() {
        var stored = new TenantConfig(null, null, null, null, null,
                new NotificationConfig(null, null, "http://h", "s3cret", null));
        TenantConfig merged = stored.masked().keepingStoredSecrets(stored);
        assertThat(merged.notifications().webhookSecret()).isEqualTo("s3cret");
        assertThat(stored.masked().notifications().webhookSecret()).isEqualTo(NotificationConfig.MASK);
    }

    @Test
    void watcherResumesFromPersistedCursorAndSavesNewOne() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        NotificationPublisher pub = mock(NotificationPublisher.class);
        Instant saved = Instant.parse("2026-01-01T00:05:00Z");
        when(jdbc.queryForList(contains("notification_cursor"), eq(Timestamp.class), anyString()))
                .thenReturn(List.of(Timestamp.from(saved)));
        when(jdbc.update(contains("UPDATE notification_cursor"), any(), any())).thenReturn(0);
        var w = new NotificationWatcher(jdbc, pub, 5, Clock.fixed(NOW, ZoneOffset.UTC));
        w.poll();

        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbc, atLeastOnce()).queryForList(contains("resolution_suggestions"), args.capture(), args.capture());
        assertThat(args.getAllValues().get(0)).isEqualTo(Timestamp.from(saved));
        verify(jdbc).update(contains("INSERT INTO notification_cursor"), eq("watcher"), eq(Timestamp.from(NOW)));
    }

    @Test
    void watcherDoesNotAdvanceCursorOnFailure() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(contains("resolution_suggestions"), any(Object[].class)))
                .thenThrow(new RuntimeException("db down"));
        new NotificationWatcher(jdbc, mock(NotificationPublisher.class), 5, Clock.fixed(NOW, ZoneOffset.UTC)).poll();
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
}
