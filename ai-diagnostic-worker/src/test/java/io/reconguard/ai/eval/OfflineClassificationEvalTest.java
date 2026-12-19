package io.reconguard.ai.eval;

import io.reconguard.ai.builder.FailureContextBuilder;
import io.reconguard.ai.dto.VectorMatchProjection;
import io.reconguard.ai.service.EmbeddingService;
import io.reconguard.ai.service.ResolutionSuggestionBuilder;
import io.reconguard.common.ai.KnownIssueText;
import io.reconguard.common.event.TransactionFailureEvent;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * G4.7: offline evaluation harness. Classifies a labelled failure dataset against the seeded known_issues catalog and
 * reports top-1 / top-3 accuracy and per-tier precision; fails below thresholds so classification regressions
 * (context template, thresholds, catalog text) are caught in CI.
 *
 * Default: deterministic lexical (TF-IDF) embedding, no Docker, no network.
 * Opt-in real model: -Dreconguard.eval.real=true (Ollama at -Dreconguard.eval.ollama-url, default
 * http://localhost:11434, model -Dreconguard.eval.ollama-model, default nomic-embed-text). Ranking is done in-memory
 * with the same cosine metric pgvector uses, so no database is required either way.
 * Thresholds: -Dreconguard.eval.min-top1 / min-top3 / min-tier-precision override the defaults.
 */
class OfflineClassificationEvalTest {

    private static final boolean REAL = Boolean.getBoolean("reconguard.eval.real");
    // Lexical floors were 0.75/0.90 against the 38-case set (scored 1.000). With the 86-case set (76 labelled, incl.
    // near-miss, abbreviation and out-of-scope noise) lexical scores 0.934 top-1 / 0.974 top-3, so the gate is 0.90/0.95.
    private static final double MIN_TOP1 = prop("reconguard.eval.min-top1", REAL ? 0.70 : 0.90);
    private static final double MIN_TOP3 = prop("reconguard.eval.min-top3", REAL ? 0.85 : 0.95);
    private static final double MIN_TIER_PRECISION = prop("reconguard.eval.min-tier-precision", 0.80);

    private record Issue(String id, String name, String description) {
    }

    private record Case(String expected, TransactionFailureEvent event) {
    }

    private record Scored(String issueId, String name, double score) {
    }

    @Test
    void classificationQualityMeetsThresholds() throws Exception {
        List<Issue> issues = loadIssues();
        List<Case> cases = loadCases();
        EmbeddingService embedder = REAL ? new OllamaHttpEmbedder() : new LexicalEmbedder(issues);

        Map<String, float[]> issueVectors = new HashMap<>();
        for (Issue i : issues) {
            issueVectors.put(i.id(), embedder.embed(KnownIssueText.embeddingText(i.name(), i.description())));
        }

        FailureContextBuilder contextBuilder = new FailureContextBuilder();
        ResolutionSuggestionBuilder tierBuilder = new ResolutionSuggestionBuilder();

        int labelled = 0, top1 = 0, top3 = 0;
        Map<String, int[]> tier = new TreeMap<>(); // tier -> {predictions, correct}
        List<String> misses = new ArrayList<>();

        for (Case c : cases) {
            float[] q = embedder.embed(contextBuilder.buildFailureContext(c.event()));
            List<Scored> ranked = issues.stream()
                    .map(i -> new Scored(i.id(), i.name(), cosine(q, issueVectors.get(i.id()))))
                    .sorted(Comparator.comparingDouble(Scored::score).reversed())
                    .toList();
            Scored best = ranked.get(0);
            String status = tierBuilder.buildSuggestion(c.event(), List.of(projection(best, issues))).getStatus();

            boolean negative = "NONE".equals(c.expected());
            boolean correct = !negative && best.issueId().equals(c.expected());
            int[] t = tier.computeIfAbsent(status, k -> new int[2]);
            t[0]++;
            if (correct) t[1]++;

            if (!negative) {
                labelled++;
                if (correct) top1++;
                if (ranked.stream().limit(3).anyMatch(s -> s.issueId().equals(c.expected()))) top3++;
                else misses.add(c.expected() + " -> " + best.issueId() + " (" + String.format("%.2f", best.score()) + ")");
            }
        }

        double a1 = (double) top1 / labelled;
        double a3 = (double) top3 / labelled;
        StringBuilder report = new StringBuilder("\n=== Offline classification eval (")
                .append(REAL ? "real embeddings" : "lexical embeddings").append(") ===\n")
                .append(String.format("cases=%d labelled=%d%n", cases.size(), labelled))
                .append(String.format("top-1 accuracy: %.3f (min %.2f)%n", a1, MIN_TOP1))
                .append(String.format("top-3 accuracy: %.3f (min %.2f)%n", a3, MIN_TOP3));
        tier.forEach((k, v) -> report.append(String.format("tier %-15s predictions=%d correct=%d precision=%.3f%n",
                k, v[0], v[1], v[0] == 0 ? 0.0 : (double) v[1] / v[0])));
        if (!misses.isEmpty()) report.append("top-3 misses: ").append(misses).append('\n');
        System.out.println(report);

        assertThat(a1).as("top-1 accuracy%s", report).isGreaterThanOrEqualTo(MIN_TOP1);
        assertThat(a3).as("top-3 accuracy%s", report).isGreaterThanOrEqualTo(MIN_TOP3);
        // Confident tiers must be precise; out-of-scope (NONE) cases landing there count as wrong.
        for (String confident : List.of("AUTO_RESOLVED", "AUTO_CLASSIFIED")) {
            int[] t = tier.get(confident);
            if (t != null && t[0] > 0) {
                assertThat((double) t[1] / t[0]).as("precision of tier %s%s", confident, report)
                        .isGreaterThanOrEqualTo(MIN_TIER_PRECISION);
            }
        }
    }

    // ---- data ----

    private static List<Issue> loadIssues() throws IOException {
        Pattern row = Pattern.compile("\\(\\s*'(ISSUE-\\d+)',\\s*'((?:[^']|'')*)',\\s*'[^']*',\\s*'((?:[^']|'')*)'");
        List<Issue> out = new ArrayList<>();
        for (String f : List.of("V6__seed_known_issues_baseline.sql", "V8__seed_remaining_known_issues.sql")) {
            Path p = Path.of("../reconciliation-engine/src/main/resources/db/migration", f);
            Matcher m = row.matcher(Files.readString(p, StandardCharsets.UTF_8));
            while (m.find()) {
                out.add(new Issue(m.group(1), m.group(2).replace("''", "'"), m.group(3).replace("''", "'")));
            }
        }
        assertThat(out).as("seeded known issues parsed").hasSize(50);
        return out;
    }

    private static List<Case> loadCases() throws IOException {
        List<Case> out = new ArrayList<>();
        try (InputStream in = OfflineClassificationEvalTest.class.getResourceAsStream("/offline-eval/labelled-failures.tsv")) {
            assertThat(in).isNotNull();
            int n = 0;
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] f = line.split("\t", -1);
                out.add(new Case(f[0], new TransactionFailureEvent("tx-" + n, "tenant-eval", "ord-" + n,
                        new BigDecimal("125.00"), "EUR", "FAILED", f[3], Instant.now(),
                        f[1].isEmpty() ? null : f[1], f[2].isEmpty() ? null : f[2], null)));
                n++;
            }
        }
        assertThat(out.size()).isGreaterThanOrEqualTo(30);
        return out;
    }

    private static VectorMatchProjection projection(Scored s, List<Issue> issues) {
        Issue i = issues.stream().filter(x -> x.id().equals(s.issueId())).findFirst().orElseThrow();
        return new VectorMatchProjection() {
            public String getIssueId() { return i.id(); }
            public String getPatternName() { return i.name(); }
            public String getCategory() { return null; }
            public String getDescription() { return i.description(); }
            public String getRecommendedAction() { return "REVIEW"; }
            public Double getSimilarity() { return s.score(); }
        };
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return na == 0 || nb == 0 ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    private static double prop(String key, double def) {
        String v = System.getProperty(key);
        return v == null ? def : Double.parseDouble(v);
    }

    // ---- embedders ----

    /** Deterministic TF-IDF over the catalog vocabulary; context-template boilerplate is ignored via stopwords. */
    static final class LexicalEmbedder implements EmbeddingService {
        private static final Set<String> STOP = Set.of("a", "an", "the", "of", "to", "in", "on", "at", "by", "for", "and",
                "or", "is", "was", "were", "be", "with", "than", "that", "this", "it", "its", "as", "from", "into",
                "after", "before", "due", "did", "not", "transaction", "failure", "context", "amount", "band", "currency",
                "status", "failed", "delay", "bucket", "gateway", "error", "code", "region", "reason",
                "eur", "1k", "100", "1", "5m", "m", "ledger", "payment");
        private final Map<String, Integer> index = new HashMap<>();
        private final Map<String, Double> idf = new HashMap<>();

        LexicalEmbedder(List<Issue> issues) {
            Map<String, Integer> df = new HashMap<>();
            for (Issue i : issues) {
                for (String t : new HashSet<>(tokens(KnownIssueText.embeddingText(i.name(), i.description())))) {
                    df.merge(t, 1, Integer::sum);
                }
            }
            for (Map.Entry<String, Integer> e : df.entrySet()) {
                index.put(e.getKey(), index.size());
                idf.put(e.getKey(), Math.log(1.0 + (double) issues.size() / e.getValue()));
            }
        }

        @Override
        public float[] embed(String text) {
            float[] v = new float[index.size()];
            for (String t : tokens(text)) {
                Integer idx = index.get(t);
                if (idx != null) v[idx] += idf.get(t).floatValue();
            }
            return v;
        }

        @Override
        public List<float[]> embedAll(List<String> texts) {
            return texts.stream().map(this::embed).toList();
        }

        private static List<String> tokens(String text) {
            List<String> out = new ArrayList<>();
            for (String w : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
                if (w.length() < 2 || STOP.contains(w)) continue;
                out.add(stem(w));
            }
            return out;
        }

        private static String stem(String w) {
            if (w.length() > 5 && w.endsWith("ing")) return w.substring(0, w.length() - 3);
            if (w.length() > 4 && w.endsWith("ed")) return w.substring(0, w.length() - 2);
            if (w.length() > 3 && w.endsWith("s")) return w.substring(0, w.length() - 1);
            return w;
        }
    }

    /** Opt-in: calls a local Ollama server (/api/embeddings) directly. */
    static final class OllamaHttpEmbedder implements EmbeddingService {
        private final HttpClient http = HttpClient.newHttpClient();
        private final String url = System.getProperty("reconguard.eval.ollama-url", "http://localhost:11434");
        private final String model = System.getProperty("reconguard.eval.ollama-model", "nomic-embed-text");

        @Override
        public float[] embed(String text) {
            try {
                String body = "{\"model\":\"" + model + "\",\"prompt\":\"" + text.replace("\\", "\\\\")
                        .replace("\"", "\\\"").replace("\n", "\\n") + "\"}";
                HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url + "/api/embeddings"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
                String s = r.body();
                int a = s.indexOf('[', s.indexOf("\"embedding\""));
                String[] parts = s.substring(a + 1, s.indexOf(']', a)).split(",");
                float[] v = new float[parts.length];
                for (int i = 0; i < v.length; i++) v[i] = Float.parseFloat(parts[i].trim());
                return v;
            } catch (Exception e) {
                throw new IllegalStateException("Ollama embedding failed (is it running with " + model + " pulled?)", e);
            }
        }

        @Override
        public List<float[]> embedAll(List<String> texts) {
            return texts.stream().map(this::embed).toList();
        }
    }
}
