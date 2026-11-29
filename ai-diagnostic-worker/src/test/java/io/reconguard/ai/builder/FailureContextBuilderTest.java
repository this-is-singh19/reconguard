package io.reconguard.ai.builder;

import io.reconguard.common.event.TransactionFailureEvent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class FailureContextBuilderTest {

    private final FailureContextBuilder builder = new FailureContextBuilder();

    @Test
    void includesGatewayErrorCodeAndRegionWhenPresent() {
        TransactionFailureEvent event = new TransactionFailureEvent(
                "tx-1", "tenant-a", "order-1", new BigDecimal("10.0000"), "USD", "FAILED",
                "timeout", Instant.now(), "stripe", "card_declined", "eu-west-1");

        String context = builder.buildFailureContext(event);

        assertThat(context).contains("Gateway: stripe\n");
        assertThat(context).contains("Error Code: card_declined\n");
        assertThat(context).contains("Region: eu-west-1\n");
    }

    @Test
    void omitsOptionalLinesWhenFieldsAreNullOrBlank() {
        TransactionFailureEvent legacy = new TransactionFailureEvent(
                "tx-1", "tenant-a", "order-1", new BigDecimal("10.0000"), "USD", "FAILED",
                null, Instant.now());
        TransactionFailureEvent blank = new TransactionFailureEvent(
                "tx-1", "tenant-a", "order-1", new BigDecimal("10.0000"), "USD", "FAILED",
                null, Instant.now(), "  ", "", null);

        assertThat(builder.buildFailureContext(legacy))
                .doesNotContain("Gateway:")
                .doesNotContain("Error Code:")
                .doesNotContain("Region:");
        assertThat(builder.buildFailureContext(blank))
                .doesNotContain("Gateway:")
                .doesNotContain("Error Code:")
                .doesNotContain("Region:");
    }

    @Test
    void delayIsBucketedAndGatewayNormalised() {
        TransactionFailureEvent event = new TransactionFailureEvent(
                "tx-1", "tenant-a", "order-1", new BigDecimal("10.0000"), "USD", "FAILED",
                "timeout", Instant.now().minusSeconds(600), "Stripe", null, null);

        String context = builder.buildFailureContext(event);

        assertThat(context).contains("Delay Bucket: 5-30m\n").contains("Gateway: stripe\n").doesNotContain("Age Minutes");
        assertThat(FailureContextBuilder.delayBucket(10)).isEqualTo("<1m");
        assertThat(FailureContextBuilder.delayBucket(3600)).isEqualTo("30m-2h");
        assertThat(FailureContextBuilder.delayBucket(200000)).isEqualTo(">=1d");
    }

    /** Guard: changing the emitted template without bumping CONTEXT_VERSION would silently mix embedding spaces. */
    @Test
    void templateShapeIsPinnedToContextVersion() {
        TransactionFailureEvent event = new TransactionFailureEvent(
                "tx-1", "tenant-a", "order-1", new BigDecimal("10.0000"), "USD", "FAILED",
                "timeout", null, "stripe", "card_declined", null);

        assertThat(FailureContextBuilder.CONTEXT_VERSION).isEqualTo(2);
        assertThat(builder.buildFailureContext(event)).isEqualTo(
                "TRANSACTION_FAILURE_CONTEXT\nAmount Band: 10-100\nCurrency: USD\nStatus: FAILED\n"
                        + "Gateway: stripe\nError Code: card_declined\nFailure Reason: timeout\n");
    }

    @Test
    void doesNotEmitIdsOrExactAmountAndRedactsFreeText() {
        TransactionFailureEvent event = new TransactionFailureEvent(
                "tx-secret-1", "tenant-secret", "order-secret", new BigDecimal("1234.5600"), "EUR", "FAILED",
                "no payment from john.doe@example.com card 4111 1111 1111 1111", Instant.now());

        String context = builder.buildFailureContext(event);

        assertThat(context)
                .doesNotContain("tx-secret-1").doesNotContain("tenant-secret").doesNotContain("order-secret")
                .doesNotContain("1234.56").doesNotContain("john.doe").doesNotContain("4111")
                .contains("[EMAIL]").contains("[NUMBER]")
                .contains("Amount Band: 1k-10k")
                .contains("Currency: EUR").contains("Status: FAILED")
                .contains("no payment from");
    }
}
