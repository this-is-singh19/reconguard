package io.reconguard.common.logging;

import org.slf4j.MDC;

/**
 * Puts tenant / order / transaction ids into the SLF4J MDC for the duration of a Kafka listener call.
 * Use with try-with-resources so the keys are always removed, even when the listener throws.
 */
public final class TransactionMdc implements AutoCloseable {

    public static final String TENANT_ID = "tenantId";
    public static final String ORDER_ID = "orderId";
    public static final String TRANSACTION_ID = "transactionId";
    public static final String CORRELATION_ID = "correlationId";
    public static final String TRACEPARENT = "traceparent";
    public static final String TRACE_ID = "traceId";

    /** Kafka record header names (PC.8). Values are UTF-8 strings; tenant and correlation are always set on outbound records. */
    public static final String TENANT_HEADER = "X-Tenant-Id";
    public static final String CORRELATION_HEADER = "X-Correlation-Id";
    public static final String TRACEPARENT_HEADER = "traceparent";

    private TransactionMdc() {
    }

    public static TransactionMdc open(String tenantId, String orderId, String transactionId) {
        put(TENANT_ID, tenantId);
        put(ORDER_ID, orderId);
        put(TRANSACTION_ID, transactionId);
        return new TransactionMdc();
    }

    /** As {@link #open(String, String, String)} plus correlationId / traceparent copied from Kafka header bytes (null = absent). */
    public static TransactionMdc open(String tenantId, String orderId, String transactionId,
                                      byte[] correlationHeader, byte[] traceparentHeader) {
        return open(tenantId, orderId, transactionId, headerValue(correlationHeader), headerValue(traceparentHeader));
    }

    /** As {@link #open(String, String, String)} plus correlationId / traceparent header values (null or blank = absent). */
    public static TransactionMdc open(String tenantId, String orderId, String transactionId,
                                      String correlationHeader, String traceparentHeader) {
        TransactionMdc mdc = open(tenantId, orderId, transactionId);
        put(CORRELATION_ID, blankToNull(correlationHeader));
        String traceparent = blankToNull(traceparentHeader);
        put(TRACEPARENT, traceparent);
        put(TRACE_ID, traceIdOf(traceparent));
        return mdc;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** UTF-8 header bytes to string; null when absent or blank. */
    public static String headerValue(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        String s = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        return s.isBlank() ? null : s;
    }

    /** W3C traceparent "00-{32 hex traceId}-{spanId}-{flags}" to traceId; null when absent/malformed. */
    static String traceIdOf(String traceparent) {
        if (traceparent == null) {
            return null;
        }
        String[] parts = traceparent.split("-");
        return parts.length >= 3 && parts[1].length() == 32 ? parts[1] : null;
    }

    private static void put(String key, String value) {
        if (value == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, value);
        }
    }

    @Override
    public void close() {
        MDC.remove(TENANT_ID);
        MDC.remove(ORDER_ID);
        MDC.remove(TRANSACTION_ID);
        MDC.remove(CORRELATION_ID);
        MDC.remove(TRACEPARENT);
        MDC.remove(TRACE_ID);
    }
}
