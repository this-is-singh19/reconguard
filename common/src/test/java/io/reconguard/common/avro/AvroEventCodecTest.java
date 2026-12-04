package io.reconguard.common.avro;

import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

class AvroEventCodecTest {

    @Test
    void transactionEventRoundTripsWithOptionalFields() {
        Instant ts = Instant.now().truncatedTo(ChronoUnit.MICROS);
        TransactionEvent full = new TransactionEvent("t1", "ten", "o1",
                new MonetaryAmount(new BigDecimal("10.25"), "usd"), TransactionEventType.PAYMENT, ts,
                "stripe", "E1", "EU", "m1", "ck");
        TransactionEvent minimal = new TransactionEvent("t2", "ten", "o2",
                new MonetaryAmount(new BigDecimal("1.00"), "EUR"), TransactionEventType.ORDER, ts);

        assertThat(AvroEventCodec.transactionEvent(AvroEventCodec.toBytes(full))).isEqualTo(full);
        assertThat(AvroEventCodec.transactionEvent(AvroEventCodec.toBytes(minimal))).isEqualTo(minimal);
    }

    @Test
    void failureEventRoundTripsWithNullTimestamp() {
        Instant ts = Instant.now().truncatedTo(ChronoUnit.MICROS);
        TransactionFailureEvent e = new TransactionFailureEvent("t", "ten", "o", new BigDecimal("5.50"), "USD",
                "FAILED", "timeout", ts, "g", "c", "r");
        TransactionFailureEvent n = new TransactionFailureEvent("t", "ten", "o", new BigDecimal("5"), "USD",
                "FAILED", null, null);

        assertThat(AvroEventCodec.failureEvent(AvroEventCodec.toBytes(e))).isEqualTo(e);
        assertThat(AvroEventCodec.failureEvent(AvroEventCodec.toBytes(n))).isEqualTo(n);
    }

    @Test
    void kafkaSerdeHandlesNullAndRoundTrips() {
        var ser = new AvroKafkaSerde.FailureEventSerializer();
        var de = new AvroKafkaSerde.FailureEventDeserializer();
        assertThat(ser.serialize("t", null)).isNull();
        assertThat(de.deserialize("t", null)).isNull();
        TransactionFailureEvent e = new TransactionFailureEvent("t", "ten", "o", new BigDecimal("5"), "USD",
                "FAILED", "x", Instant.EPOCH);
        assertThat(de.deserialize("t", ser.serialize("t", e))).isEqualTo(e);
    }

    @Test
    void payloadCarriesNoJavaClassName() {
        TransactionFailureEvent e = new TransactionFailureEvent("t", "ten", "o", new BigDecimal("5"), "USD",
                "FAILED", "x", Instant.EPOCH);
        assertThat(new String(AvroEventCodec.toBytes(e))).doesNotContain("io.reconguard");
    }
}
