package io.reconguard.common.model;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

/**
 * Canonical transaction event. {@code gateway}, {@code errorCode} and {@code region} are optional
 * (nullable) and were added after the initial contract; the 6-arg constructor keeps older call sites
 * compiling. Older JSON payloads without these properties still deserialize (they become null).
 */
public record TransactionEvent(
        @NotBlank(message = "Transaction ID cannot be blank")
        String transactionId,

        @NotBlank(message = "Tenant ID cannot be blank")
        String tenantId,

        @NotBlank(message = "Order ID cannot be blank")
        String orderId,

        @NotNull(message = "Monetary amount block is required")
        @Valid // Critical: Forces Spring to validate fields inside the MonetaryAmount record too
        MonetaryAmount monetaryAmount,

        @NotNull(message = "Transaction type is required (ORDER, PAYMENT, REFUND, CHARGEBACK, FEE, SETTLEMENT)")
        TransactionEventType type,

        @NotNull(message = "Timestamp is required")
        Instant timestamp,

        String gateway,
        String errorCode,
        String region,

        /** G1.4: unique id of this delivery (separate from transactionId). Null on older producers. */
        String messageId,

        /** G1.1: key that ties the legs of one business transaction together. Null means "use orderId". */
        String correlationKey
) {
    public TransactionEvent(String transactionId, String tenantId, String orderId,
                            MonetaryAmount monetaryAmount, TransactionEventType type, Instant timestamp) {
        this(transactionId, tenantId, orderId, monetaryAmount, type, timestamp, null, null, null, null, null);
    }

    /** Compat constructor for call sites written before {@code messageId} / {@code correlationKey} existed. */
    public TransactionEvent(String transactionId, String tenantId, String orderId,
                            MonetaryAmount monetaryAmount, TransactionEventType type, Instant timestamp,
                            String gateway, String errorCode, String region) {
        this(transactionId, tenantId, orderId, monetaryAmount, type, timestamp, gateway, errorCode, region, null, null);
    }

    /**
     * G1.1: the correlation key used for partitioning and matching. Defaults to {@code orderId} when the gateway
     * did not supply one. Kafka key is {@code tenantId:effectiveCorrelationKey()}.
     */
    public String effectiveCorrelationKey() {
        return correlationKey != null && !correlationKey.isBlank() ? correlationKey : orderId;
    }

    /** G1.4: the dedup id of this delivery. Falls back to {@code transactionId} for events without a messageId. */
    public String effectiveMessageId() {
        return messageId != null && !messageId.isBlank() ? messageId : transactionId;
    }

    public TransactionEvent withMessageId(String newMessageId) {
        return new TransactionEvent(transactionId, tenantId, orderId, monetaryAmount, type, timestamp,
                gateway, errorCode, region, newMessageId, correlationKey);
    }

    public TransactionEvent withCorrelationKey(String newCorrelationKey) {
        return new TransactionEvent(transactionId, tenantId, orderId, monetaryAmount, type, timestamp,
                gateway, errorCode, region, messageId, newCorrelationKey);
    }
}
