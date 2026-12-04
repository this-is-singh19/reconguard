package io.reconguard.ai.builder;

import io.reconguard.common.event.TransactionFailureEvent;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;

@Component
public class FailureContextBuilder {

    /**
     * G4.2: version of this text template. Stored next to every failure embedding (reconciliation_failures.context_version)
     * so embeddings from an older template can be found and re-embedded. Bump on any change to the emitted text.
     * v1: exact "Age Minutes"; v2: bucketed "Delay Bucket", gateway normalised to lower case.
     */
    public static final int CONTEXT_VERSION =
            io.reconguard.common.ai.EmbeddingVersions.FAILURE_CONTEXT_VERSION;

    /**
     * Builds a structured text representation of a transaction failure suitable
     * for vector embedding and semantic similarity matching.
     */
    public String buildFailureContext(TransactionFailureEvent event) {
        if (event == null) {
            return "";
        }

        StringBuilder context = new StringBuilder();

        // D9: tenant/transaction/order IDs carry no classification signal and are never embedded.
        // Amount is reduced to an order-of-magnitude bucket; currency/status/reason/gateway/error code kept.
        context.append("TRANSACTION_FAILURE_CONTEXT\n")
               .append("Amount Band: ").append(amountBand(event.amount())).append("\n")
               .append("Currency: ").append(sanitize(event.currency())).append("\n")
               .append("Status: ").append(sanitize(event.status())).append("\n");

        if (event.eventTimestamp() != null) {
            long delaySeconds = Duration.between(event.eventTimestamp(), Instant.now()).getSeconds();
            context.append("Delay Bucket: ").append(delayBucket(delaySeconds)).append("\n");
        }

        if (hasText(event.gateway())) {
            context.append("Gateway: ").append(redact(event.gateway()).toLowerCase(java.util.Locale.ROOT)).append("\n");
        }
        if (hasText(event.errorCode())) {
            context.append("Error Code: ").append(redact(event.errorCode())).append("\n");
        }
        if (hasText(event.region())) {
            context.append("Region: ").append(redact(event.region())).append("\n");
        }

        if (event.failureReason() != null && !event.failureReason().isBlank()) {
            context.append("Failure Reason: ").append(redact(event.failureReason())).append("\n");
        } else {
            context.append("Failure Reason: Unmatched window expiration / missing pair event\n");
        }

        return context.toString();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String sanitize(String value) {
        return value != null ? redact(value) : "UNKNOWN";
    }

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern LONG_DIGITS = Pattern.compile("\\b\\d(?:[ -]?\\d){8,}\\b");
    private static final Pattern UUID = Pattern.compile(
            "\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b");

    /** Masks emails, UUIDs and 9+ digit runs (cards, accounts) in free text. */
    static String redact(String value) {
        String v = value.trim();
        v = EMAIL.matcher(v).replaceAll("[EMAIL]");
        v = UUID.matcher(v).replaceAll("[ID]");
        return LONG_DIGITS.matcher(v).replaceAll("[NUMBER]");
    }

    /** Coarse delay bucket: the exact number of seconds is noise for similarity, the order of magnitude is signal. */
    static String delayBucket(long seconds) {
        if (seconds < 60) return "<1m";
        if (seconds < 300) return "1-5m";
        if (seconds < 1800) return "5-30m";
        if (seconds < 7200) return "30m-2h";
        if (seconds < 86400) return "2h-1d";
        return ">=1d";
    }

    private static String amountBand(BigDecimal amount) {
        if (amount == null) {
            return "UNKNOWN";
        }
        BigDecimal a = amount.abs();
        if (a.compareTo(BigDecimal.ONE) < 0) return "<1";
        if (a.compareTo(BigDecimal.TEN) < 0) return "1-10";
        if (a.compareTo(new BigDecimal("100")) < 0) return "10-100";
        if (a.compareTo(new BigDecimal("1000")) < 0) return "100-1k";
        if (a.compareTo(new BigDecimal("10000")) < 0) return "1k-10k";
        if (a.compareTo(new BigDecimal("100000")) < 0) return "10k-100k";
        return ">=100k";
    }
}