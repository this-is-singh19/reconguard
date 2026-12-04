package io.reconguard.common.avro;

import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.model.TransactionEvent;
import org.apache.kafka.common.serialization.Deserializer;
import org.apache.kafka.common.serialization.Serializer;

/**
 * G3.5: opt-in Kafka (de)serializers using {@link AvroEventCodec}. Not wired by default: switching a topic needs a
 * dual-read migration for in-flight JSON records (ADR 0038). Select via
 * {@code value.serializer}/{@code value.deserializer} class names.
 */
public final class AvroKafkaSerde {

    private AvroKafkaSerde() {}

    public static class TransactionEventSerializer implements Serializer<TransactionEvent> {
        @Override public byte[] serialize(String topic, TransactionEvent data) {
            return data == null ? null : AvroEventCodec.toBytes(data);
        }
    }

    public static class TransactionEventDeserializer implements Deserializer<TransactionEvent> {
        @Override public TransactionEvent deserialize(String topic, byte[] data) {
            return data == null ? null : AvroEventCodec.transactionEvent(data);
        }
    }

    public static class FailureEventSerializer implements Serializer<TransactionFailureEvent> {
        @Override public byte[] serialize(String topic, TransactionFailureEvent data) {
            return data == null ? null : AvroEventCodec.toBytes(data);
        }
    }

    public static class FailureEventDeserializer implements Deserializer<TransactionFailureEvent> {
        @Override public TransactionFailureEvent deserialize(String topic, byte[] data) {
            return data == null ? null : AvroEventCodec.failureEvent(data);
        }
    }
}
