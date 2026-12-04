package io.reconguard.reconciliation.anomaly;

import io.micrometer.core.instrument.MeterRegistry;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import io.reconguard.reconciliation.anomaly.AnomalyEvent.Kind;
import io.reconguard.reconciliation.anomaly.AnomalyEvent.Severity;
import io.reconguard.reconciliation.audit.AuditService;
import io.reconguard.reconciliation.notification.NotificationEvent;
import io.reconguard.reconciliation.notification.NotificationPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * G4.5: per-tenant anomaly guard. Feed it events ({@link #observe}) and match outcomes ({@link #observeOutcome});
 * detections are persisted to {@code anomalies}, audited and counted ({@value #METRIC}). It only observes and
 * never blocks or alters reconciliation; persistence failures are logged and swallowed.
 */
@Service
public class AnomalyDetectionService {

    public static final String METRIC = "reconguard.recon.anomalies";
    public static final String ACTION = "ANOMALY_DETECTED";
    private static final Logger log = LoggerFactory.getLogger(AnomalyDetectionService.class);
    private static final Duration BUCKET = Duration.ofMinutes(1);

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final MeterRegistry registry;
    private final AnomalyProperties props;
    private final Map<String, TenantState> states = new ConcurrentHashMap<>();

    private final NotificationPublisher notifications;

    public AnomalyDetectionService(JdbcTemplate jdbc, AuditService audit, MeterRegistry registry) {
        this(jdbc, audit, registry, AnomalyProperties.defaults(), null);
    }

    public AnomalyDetectionService(JdbcTemplate jdbc, AuditService audit, MeterRegistry registry,
                                   NotificationPublisher notifications) {
        this(jdbc, audit, registry, AnomalyProperties.defaults(), notifications);
    }

    public AnomalyDetectionService(JdbcTemplate jdbc, AuditService audit, MeterRegistry registry,
                                   AnomalyProperties props) {
        this(jdbc, audit, registry, props, null);
    }

    @Autowired
    public AnomalyDetectionService(JdbcTemplate jdbc, AuditService audit, MeterRegistry registry,
                                   AnomalyProperties props, NotificationPublisher notifications) {
        this.props = props;
        this.jdbc = jdbc;
        this.audit = audit;
        this.registry = registry;
        this.notifications = notifications;
    }

    /** Evaluate one inbound event. Returns detections (already recorded). */
    public List<AnomalyEvent> observe(TransactionEvent e, Instant now) {
        List<AnomalyEvent> found = new ArrayList<>();
        TenantState s = states.computeIfAbsent(e.tenantId(), t -> new TenantState(props));
        synchronized (s) {
            long bucket = now.getEpochSecond() / BUCKET.toSeconds();
            if (s.bucket != bucket) {
                if (s.bucket >= 0) {
                    Double z = s.volume.observe(s.bucketCount);
                    if (z != null && z > 0) {
                        found.add(new AnomalyEvent(e.tenantId(), Kind.VOLUME_SPIKE, severity(z, 6),
                                z, "per-minute volume " + s.bucketCount + " z=" + String.format("%.1f", z), now));
                    }
                }
                s.bucket = bucket;
                s.bucketCount = 0;
            }
            s.bucketCount++;

            int burst = s.burst.observe(now);
            if (burst > 0) {
                found.add(new AnomalyEvent(e.tenantId(), Kind.BURST, Severity.MEDIUM, burst,
                        burst + " events within " + props.burstWindow().toSeconds() + "s", now));
            }
            if (e.type() == TransactionEventType.PAYMENT && e.monetaryAmount() != null) {
                String dup = s.dup.observe(e.transactionId(), e.monetaryAmount().value(),
                        e.monetaryAmount().currency(), now);
                if (dup != null) {
                    found.add(new AnomalyEvent(e.tenantId(), Kind.NEAR_DUPLICATE_PAYMENT, Severity.HIGH, 1,
                            "tx " + e.transactionId() + " duplicates " + dup, now));
                }
            }
        }
        found.forEach(this::record);
        return found;
    }

    /** Report whether a leg ended up matched or not (unmatched = swept to FAILED / unresolved). */
    public List<AnomalyEvent> observeOutcome(String tenantId, boolean matched, Instant now) {
        TenantState s = states.computeIfAbsent(tenantId, t -> new TenantState(props));
        AnomalyEvent ev = null;
        synchronized (s) {
            s.windowTotal++;
            if (!matched) {
                s.windowUnmatched++;
            }
            if (s.windowTotal >= props.windowOutcomes()) {
                double rate = (double) s.windowUnmatched / s.windowTotal;
                if (AnomalyDetectors.mismatchSpike(s.windowTotal, s.windowUnmatched, s.baselineRate,
                        props.spikeFactor(), props.minRate(), props.windowOutcomes())) {
                    ev = new AnomalyEvent(tenantId, Kind.MISMATCH_RATE_SPIKE,
                            severity(rate / Math.max(s.baselineRate, 0.01), 10), rate,
                            "mismatch rate " + String.format("%.2f", rate) + " baseline "
                                    + String.format("%.2f", s.baselineRate), now);
                } else {
                    // only learn the baseline from non-spike windows
                    s.baselineRate = s.baselineInit ? 0.8 * s.baselineRate + 0.2 * rate : rate;
                    s.baselineInit = true;
                }
                s.windowTotal = 0;
                s.windowUnmatched = 0;
            }
        }
        if (ev == null) {
            return List.of();
        }
        record(ev);
        return List.of(ev);
    }

    /** Newest-first page of the tenant's recorded anomalies. */
    public List<AnomalyRow> list(String tenantId, int page, int size) {
        return jdbc.query("SELECT id, kind, severity, score, details, detected_at FROM anomalies "
                        + "WHERE tenant_id = ? ORDER BY detected_at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new AnomalyRow(rs.getLong("id"), rs.getString("kind"), rs.getString("severity"),
                        rs.getObject("score") == null ? null : rs.getDouble("score"), rs.getString("details"),
                        rs.getTimestamp("detected_at").toInstant()),
                tenantId, size, (long) page * size);
    }

    public long count(String tenantId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM anomalies WHERE tenant_id = ?", Long.class, tenantId);
        return n == null ? 0 : n;
    }

    public record AnomalyRow(long id, String kind, String severity, Double score, String details, Instant detectedAt) {
    }

    public void record(AnomalyEvent a) {
        registry.counter(METRIC, "tenant", a.tenantId(), "kind", a.kind().name()).increment();
        try {
            jdbc.update("INSERT INTO anomalies (tenant_id, kind, severity, score, details) VALUES (?, ?, ?, ?, ?)",
                    a.tenantId(), a.kind().name(), a.severity().name(), a.score(), a.details());
            audit.record(a.tenantId(), "anomaly-guard", ACTION, "anomaly", a.kind().name(), a.details());
        } catch (RuntimeException ex) {
            log.warn("Could not persist anomaly {} for tenant {}", a.kind(), a.tenantId(), ex);
        }
        if (notifications != null) {
            notifications.publish(new NotificationEvent(a.tenantId(), NotificationEvent.Kind.ANOMALY,
                    a.severity().name(), "Anomaly: " + a.kind(), a.details(), a.detectedAt()));
        }
    }

    private static Severity severity(double ratio, double highAt) {
        return ratio >= highAt ? Severity.HIGH : Severity.MEDIUM;
    }

    private static final class TenantState {
        final AnomalyDetectors.Ewma volume;
        final AnomalyDetectors.Burst burst;
        final AnomalyDetectors.NearDuplicate dup;
        long bucket = -1;
        long bucketCount;
        long windowTotal;
        long windowUnmatched;
        double baselineRate;
        boolean baselineInit;

        TenantState(AnomalyProperties p) {
            volume = new AnomalyDetectors.Ewma(p.ewmaAlpha(), p.volumeZThreshold(), p.volumeWarmupBuckets());
            burst = new AnomalyDetectors.Burst(p.burstWindow(), p.burstMax());
            dup = new AnomalyDetectors.NearDuplicate(p.duplicateWindow(), p.duplicateMaxRemembered());
        }
    }
}
