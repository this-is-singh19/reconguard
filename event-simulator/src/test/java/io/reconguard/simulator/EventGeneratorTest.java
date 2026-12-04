package io.reconguard.simulator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.reconguard.common.model.TransactionEvent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class EventGeneratorTest {

    private static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");
    private final ObjectMapper om = new ObjectMapper().registerModule(new JavaTimeModule());

    private SimulatorConfig cfg(long seed, int groups, Map<Scenario, Integer> w) {
        return new SimulatorConfig(seed, List.of("t1", "t2"), groups, 10, BASE, w);
    }

    private Map<Scenario, Integer> only(Scenario s) {
        Map<Scenario, Integer> w = new EnumMap<>(Scenario.class);
        w.put(s, 1);
        return w;
    }

    private TransactionEvent parse(SimulatedRequest r) throws Exception {
        return om.readValue(r.body(), TransactionEvent.class);
    }

    @Test
    void sameSeedIsDeterministicAndDifferentSeedDiffers() {
        var a = new EventGenerator(cfg(7, 200, SimulatorConfig.defaultWeights())).generate();
        var b = new EventGenerator(cfg(7, 200, SimulatorConfig.defaultWeights())).generate();
        var c = new EventGenerator(cfg(8, 200, SimulatorConfig.defaultWeights())).generate();
        assertThat(a).isEqualTo(b);
        assertThat(a).isNotEqualTo(c);
    }

    @Test
    void scenarioMixRoughlyFollowsWeights() {
        var reqs = new EventGenerator(cfg(1, 5000, SimulatorConfig.defaultWeights())).generate();
        Map<Scenario, Long> groups = reqs.stream().collect(Collectors.groupingBy(SimulatedRequest::scenario,
                Collectors.collectingAndThen(Collectors.mapping(SimulatedRequest::groupId, Collectors.toSet()),
                        s -> (long) s.size())));
        assertThat(groups.keySet()).containsExactlyInAnyOrder(Scenario.values());
        assertThat(groups.get(Scenario.MATCHED_PAIR)).isBetween(2700L, 3300L); // 60% of 5000
        assertThat(groups.get(Scenario.MALFORMED)).isBetween(50L, 160L);       // 2%
    }

    @Test
    void matchedPairIsOppositeTypesSameCurrencyAndAmountWithinWindow() throws Exception {
        var reqs = new EventGenerator(cfg(3, 20, only(Scenario.MATCHED_PAIR))).generate();
        assertThat(reqs).hasSize(40);
        for (int i = 0; i < reqs.size(); i += 2) {
            TransactionEvent o = parse(reqs.get(i));
            TransactionEvent p = parse(reqs.get(i + 1));
            assertThat(o.type()).isNotEqualTo(p.type());
            assertThat(o.orderId()).isEqualTo(p.orderId());
            assertThat(o.monetaryAmount()).isEqualTo(p.monetaryAmount());
            assertThat(Duration.between(o.timestamp(), p.timestamp()).abs().getSeconds()).isLessThanOrEqualTo(120);
        }
    }

    @Test
    void duplicateRepeatsIdempotencyKeyAndBody() {
        var reqs = new EventGenerator(cfg(3, 5, only(Scenario.DUPLICATE))).generate();
        assertThat(reqs).hasSize(15);
        assertThat(reqs.get(1).idempotencyKey()).isEqualTo(reqs.get(0).idempotencyKey());
        assertThat(reqs.get(1).body()).isEqualTo(reqs.get(0).body());
    }

    @Test
    void malformedAreMarkedExpectRejectedAndNeverValid() {
        var reqs = new EventGenerator(cfg(3, 30, only(Scenario.MALFORMED))).generate();
        assertThat(reqs).hasSize(30).allMatch(SimulatedRequest::expectRejected);
        for (var r : reqs) {
            try {
                assertThat(parse(r).transactionId()).isBlank(); // parses but invalid
            } catch (Exception expected) {
                // unparsable JSON is the other malformed flavour
            }
        }
    }

    @Test
    void driftExceedsToleranceAndLatePaymentExceedsWindow() throws Exception {
        var drift = new EventGenerator(cfg(5, 10, only(Scenario.AMOUNT_DRIFT))).generate();
        for (int i = 0; i < drift.size(); i += 2) {
            BigDecimal diff = parse(drift.get(i + 1)).monetaryAmount().value()
                    .subtract(parse(drift.get(i)).monetaryAmount().value()).abs();
            assertThat(diff).isGreaterThan(new BigDecimal("0.02"));
        }
        var late = new EventGenerator(cfg(5, 10, only(Scenario.LATE_PAYMENT))).generate();
        for (int i = 0; i < late.size(); i += 2) {
            assertThat(Duration.between(parse(late.get(i)).timestamp(), parse(late.get(i + 1)).timestamp()).getSeconds())
                    .isGreaterThan(120);
        }
    }

    @Test
    void hmacMatchesKnownVector() {
        // RFC 4231 test case 2
        assertThat(Hmac.sign("what do ya want for nothing?", "Jefe"))
                .isEqualTo("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843");
        assertThat(Hmac.sign("a", "k")).isNotEqualTo(Hmac.sign("a", "k2")).hasSize(64);
    }
}
