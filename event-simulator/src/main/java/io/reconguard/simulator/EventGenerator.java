package io.reconguard.simulator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Deterministic: same {@link SimulatorConfig} (seed, baseTime, weights) always yields the same requests. */
public class EventGenerator {

    private static final String[] CURRENCIES = {"USD", "EUR", "GBP"};
    private static final String[] GATEWAYS = {"stripe", "adyen", "paypal"};

    private final SimulatorConfig cfg;
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public EventGenerator(SimulatorConfig cfg) {
        this.cfg = cfg;
    }

    public List<SimulatedRequest> generate() {
        Random rnd = new Random(cfg.seed());
        List<SimulatedRequest> out = new ArrayList<>();
        long gapMs = cfg.ratePerSecond() > 0 ? Math.max(1, Math.round(1000.0 / cfg.ratePerSecond())) : 0;
        for (int i = 0; i < cfg.groups(); i++) {
            String tenant = cfg.tenants().get(rnd.nextInt(cfg.tenants().size()));
            Scenario s = pick(rnd);
            long start = i * gapMs;
            Instant t0 = cfg.baseTime().plusMillis(start);
            String gid = "sim-" + cfg.seed() + "-" + i;
            BigDecimal amt = BigDecimal.valueOf(1000 + rnd.nextInt(99000), 2);
            String cur = CURRENCIES[rnd.nextInt(CURRENCIES.length)];
            String gw = GATEWAYS[rnd.nextInt(GATEWAYS.length)];
            String orderId = "ORD-" + gid;
            switch (s) {
                case MATCHED_PAIR -> {
                    out.add(req(s, tenant, gid, "o", ev(gid, "o", tenant, orderId, amt, cur, TransactionEventType.ORDER, t0, gw), start));
                    out.add(req(s, tenant, gid, "p", ev(gid, "p", tenant, orderId, amt, cur, TransactionEventType.PAYMENT,
                            t0.plusSeconds(1 + rnd.nextInt(30)), gw), start + 10));
                }
                case LATE_PAYMENT -> {
                    out.add(req(s, tenant, gid, "o", ev(gid, "o", tenant, orderId, amt, cur, TransactionEventType.ORDER, t0, gw), start));
                    long lateSec = 150 + rnd.nextInt(300); // beyond the 120s max-time-window
                    out.add(req(s, tenant, gid, "p", ev(gid, "p", tenant, orderId, amt, cur, TransactionEventType.PAYMENT,
                            t0.plusSeconds(lateSec), gw), start + lateSec * 1000));
                }
                case DUPLICATE -> {
                    SimulatedRequest o = req(s, tenant, gid, "o", ev(gid, "o", tenant, orderId, amt, cur, TransactionEventType.ORDER, t0, gw), start);
                    out.add(o);
                    out.add(new SimulatedRequest(o.tenantId(), o.idempotencyKey(), o.body(), s, gid, start + 5, false));
                    out.add(req(s, tenant, gid, "p", ev(gid, "p", tenant, orderId, amt, cur, TransactionEventType.PAYMENT,
                            t0.plusSeconds(2), gw), start + 10));
                }
                case REORDERED -> {
                    // payment is sent first although its timestamp is later
                    out.add(req(s, tenant, gid, "p", ev(gid, "p", tenant, orderId, amt, cur, TransactionEventType.PAYMENT,
                            t0.plusSeconds(5), gw), start));
                    out.add(req(s, tenant, gid, "o", ev(gid, "o", tenant, orderId, amt, cur, TransactionEventType.ORDER, t0, gw), start + 500));
                }
                case AMOUNT_DRIFT -> {
                    BigDecimal drift = BigDecimal.valueOf(5 + rnd.nextInt(500), 2); // >= 0.05, above the 0.02 tolerance
                    out.add(req(s, tenant, gid, "o", ev(gid, "o", tenant, orderId, amt, cur, TransactionEventType.ORDER, t0, gw), start));
                    out.add(req(s, tenant, gid, "p", ev(gid, "p", tenant, orderId, amt.add(drift), cur, TransactionEventType.PAYMENT,
                            t0.plusSeconds(2), gw), start + 10));
                }
                case MISSING_LEG -> {
                    TransactionEventType t = rnd.nextBoolean() ? TransactionEventType.ORDER : TransactionEventType.PAYMENT;
                    out.add(req(s, tenant, gid, "x", ev(gid, "x", tenant, orderId, amt, cur, t, t0, gw), start));
                }
                case FX_VARIANCE -> {
                    String other = cur.equals("USD") ? "EUR" : "USD";
                    BigDecimal rate = BigDecimal.valueOf(80 + rnd.nextInt(40), 2); // 0.80 - 1.19
                    out.add(req(s, tenant, gid, "o", ev(gid, "o", tenant, orderId, amt, cur, TransactionEventType.ORDER, t0, gw), start));
                    out.add(req(s, tenant, gid, "p", ev(gid, "p", tenant, orderId,
                            amt.multiply(rate).setScale(2, RoundingMode.HALF_UP), other, TransactionEventType.PAYMENT,
                            t0.plusSeconds(2), gw), start + 10));
                }
                case MALFORMED -> {
                    String body = switch (rnd.nextInt(3)) {
                        case 0 -> "{\"transactionId\":\"" + gid + "\",\"tenantId\":";           // truncated JSON
                        case 1 -> "{\"transactionId\":\"\",\"tenantId\":\"" + tenant + "\"}";   // missing required fields
                        default -> "not-json-at-all";
                    };
                    out.add(new SimulatedRequest(tenant, gid + "-bad", body, s, gid, start, true));
                }
            }
        }
        return out;
    }

    private Scenario pick(Random rnd) {
        Map<Scenario, Integer> w = cfg.weights();
        int total = w.values().stream().mapToInt(Integer::intValue).sum();
        int r = rnd.nextInt(total);
        for (Scenario s : Scenario.values()) {
            int weight = w.getOrDefault(s, 0);
            if (r < weight) return s;
            r -= weight;
        }
        throw new IllegalStateException("unreachable");
    }

    private TransactionEvent ev(String gid, String leg, String tenant, String orderId, BigDecimal amt, String cur,
                                TransactionEventType type, Instant ts, String gw) {
        return new TransactionEvent(gid + "-" + leg, tenant, orderId, new MonetaryAmount(amt, cur), type, ts,
                gw, null, "eu-west-1");
    }

    private SimulatedRequest req(Scenario s, String tenant, String gid, String leg, TransactionEvent e, long offsetMs) {
        try {
            return new SimulatedRequest(tenant, gid + "-" + leg, mapper.writeValueAsString(e), s, gid, offsetMs, false);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
