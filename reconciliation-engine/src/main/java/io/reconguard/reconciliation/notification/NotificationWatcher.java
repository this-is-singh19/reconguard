package io.reconguard.reconciliation.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * G5.7: polls tables written by other components (the AI worker's NEEDS_REVIEW suggestions, the DLQ consumer) and
 * raises one aggregated notification per tenant per poll. The watermark is persisted in {@code notification_cursor}, so a restart resumes where it stopped.
 */
@Component
public class NotificationWatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationWatcher.class);

    private final JdbcTemplate jdbc;
    private final NotificationPublisher publisher;
    private final Clock clock;
    private final int dlqThreshold;
    static final String CURSOR = "watcher";

    private final Instant startedAt;
    private Instant lastPoll;

    @Autowired
    public NotificationWatcher(JdbcTemplate jdbc, NotificationPublisher publisher,
                               @Value("${reconguard.notifications.dlq-growth-threshold:5}") int dlqThreshold) {
        this(jdbc, publisher, dlqThreshold, Clock.systemUTC());
    }

    NotificationWatcher(JdbcTemplate jdbc, NotificationPublisher publisher, int dlqThreshold, Clock clock) {
        this.jdbc = jdbc;
        this.publisher = publisher;
        this.dlqThreshold = dlqThreshold;
        this.clock = clock;
        this.startedAt = clock.instant();
    }

    @Scheduled(fixedDelayString = "${reconguard.notifications.poll-interval-ms:60000}")
    public void poll() {
        Instant to = clock.instant();
        try {
            Instant from = lastPoll != null ? lastPoll : loadCursor();
            for (Map<String, Object> r : query("resolution_suggestions", "status = 'NEEDS_REVIEW'", "created_at", from, to)) {
                long n = ((Number) r.get("n")).longValue();
                publisher.publish(new NotificationEvent((String) r.get("tenant_id"), NotificationEvent.Kind.NEEDS_REVIEW,
                        "MEDIUM", "Transactions need review", n + " AI suggestion(s) need manual review", to));
            }
            for (Map<String, Object> r : query("dead_letter_events", "status = 'DEAD' AND tenant_id IS NOT NULL",
                    "received_at", from, to)) {
                long n = ((Number) r.get("n")).longValue();
                if (n >= dlqThreshold) {
                    publisher.publish(new NotificationEvent((String) r.get("tenant_id"),
                            NotificationEvent.Kind.DLQ_GROWTH, "HIGH", "Dead-letter queue growing",
                            n + " records dead-lettered since " + from, to));
                }
            }
            saveCursor(to);
            lastPoll = to;
        } catch (RuntimeException e) {
            log.warn("Notification watcher poll failed; will retry same window", e);
        }
    }

    private Instant loadCursor() {
        List<Timestamp> rows = jdbc.queryForList("SELECT last_poll FROM notification_cursor WHERE name = ?",
                Timestamp.class, CURSOR);
        return rows == null || rows.isEmpty() || rows.get(0) == null ? startedAt : rows.get(0).toInstant();
    }

    private void saveCursor(Instant to) {
        int updated = jdbc.update("UPDATE notification_cursor SET last_poll = ? WHERE name = ?", Timestamp.from(to), CURSOR);
        if (updated == 0) {
            jdbc.update("INSERT INTO notification_cursor (name, last_poll) VALUES (?, ?)", CURSOR, Timestamp.from(to));
        }
    }

    private List<Map<String, Object>> query(String table, String where, String tsCol, Instant from, Instant to) {
        return jdbc.queryForList("SELECT tenant_id, COUNT(*) AS n FROM " + table + " WHERE " + where + " AND " + tsCol
                        + " > ? AND " + tsCol + " <= ? GROUP BY tenant_id", Timestamp.from(from), Timestamp.from(to));
    }
}
