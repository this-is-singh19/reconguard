package io.reconguard.ingestion.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.reconguard.common.model.TransactionEventType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.Instant;

/** Provider-neutral gateway payload; {@code amountMinor} is in the currency's minor unit (cents, yen, ...). */
public record GenericGatewayPayload(
        @NotBlank @JsonProperty("transactionId") String transactionId,
        @NotBlank @JsonProperty("orderId") String orderId,
        @NotNull @Positive @JsonProperty("amountMinor") Long amountMinor,
        @NotBlank @JsonProperty("currency") String currency,
        @NotNull @JsonProperty("type") TransactionEventType type,
        @JsonProperty("timestamp") Instant timestamp
) implements GatewayPayload {

    @Override public String getGatewayTransactionId() { return transactionId; }
    @Override public String getOrderId() { return orderId; }
    @Override public BigDecimal getAmountInBaseUnit() { return MinorUnits.toMajor(amountMinor, currency); }
    @Override public String getCurrency() { return currency; }
    @Override public TransactionEventType getType() { return type; }
    @Override public Instant getEventTimestamp() { return timestamp; }
}
