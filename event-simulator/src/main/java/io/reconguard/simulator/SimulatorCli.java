package io.reconguard.simulator;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Usage: --url http://localhost:8081 --secret S --tenants t1,t2 --groups 100 --rate 20 --seed 42 [--dry-run]
 * The secret may also come from RECONGUARD_WEBHOOK_SECRET. Events are sent in offset order, paced by --rate.
 */
public class SimulatorCli {

    public static void main(String[] args) throws Exception {
        Map<String, String> a = parse(args);
        String url = a.getOrDefault("url", "http://localhost:8081");
        String secret = a.getOrDefault("secret", System.getenv("RECONGUARD_WEBHOOK_SECRET"));
        boolean dry = a.containsKey("dry-run");
        if (!dry && (secret == null || secret.isBlank())) {
            System.err.println("--secret or RECONGUARD_WEBHOOK_SECRET required (or --dry-run)");
            System.exit(2);
        }
        SimulatorConfig cfg = new SimulatorConfig(
                Long.parseLong(a.getOrDefault("seed", "42")),
                List.of(a.getOrDefault("tenants", "tenant-a").split(",")),
                Integer.parseInt(a.getOrDefault("groups", "100")),
                Double.parseDouble(a.getOrDefault("rate", "20")),
                Instant.now(), SimulatorConfig.defaultWeights());
        List<SimulatedRequest> reqs = new EventGenerator(cfg).generate().stream()
                .sorted(Comparator.comparingLong(SimulatedRequest::offsetMs)).toList();

        Map<Scenario, Integer> counts = new EnumMap<>(Scenario.class);
        reqs.forEach(r -> counts.merge(r.scenario(), 1, Integer::sum));
        System.out.println("generated " + reqs.size() + " requests: " + counts);
        if (dry) return;

        HttpClient http = HttpClient.newHttpClient();
        long begin = System.currentTimeMillis();
        int ok = 0, rejected = 0, unexpected = 0;
        for (SimulatedRequest r : reqs) {
            long wait = r.offsetMs() - (System.currentTimeMillis() - begin);
            if (wait > 0) Thread.sleep(Math.min(wait, 2000)); // cap so late-payment legs do not stall a demo
            HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create(url + "/api/v1/webhooks/transactions"))
                    .header("Content-Type", "application/json")
                    .header("X-Tenant-Id", r.tenantId())
                    .header("X-Idempotency-Key", r.idempotencyKey())
                    .header("X-Signature", Hmac.sign(r.body(), secret))
                    .POST(HttpRequest.BodyPublishers.ofString(r.body(), StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString());
            boolean accepted = resp.statusCode() / 100 == 2;
            if (accepted && !r.expectRejected()) ok++;
            else if (!accepted && r.expectRejected()) rejected++;
            else unexpected++;
        }
        System.out.printf("done: accepted=%d rejected-as-expected=%d unexpected=%d%n", ok, rejected, unexpected);
    }

    static Map<String, String> parse(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) continue;
            String k = args[i].substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) m.put(k, args[++i]);
            else m.put(k, "true");
        }
        return m;
    }
}
