package io.reconguard.common.avro;

import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.model.MonetaryAmount;
import io.reconguard.common.model.TransactionEvent;
import io.reconguard.common.model.TransactionEventType;
import org.apache.avro.Schema;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericDatumReader;
import org.apache.avro.generic.GenericDatumWriter;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.io.BinaryDecoder;
import org.apache.avro.io.DecoderFactory;
import org.apache.avro.io.EncoderFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * G3.5: maps the event records to and from Avro binary using the schemas in {@code avro/*.avsc}. The payload carries
 * no Java class name, so records can move or be renamed without breaking the wire (unlike {@code __TypeId__} JSON).
 * Registry-free: the writer schema is the compiled-in one; schema evolution is gated by SchemaCompatibilityTest.
 */
public final class AvroEventCodec {

    public static final Schema TRANSACTION_EVENT = load("TransactionEvent");
    public static final Schema FAILURE_EVENT = load("TransactionFailureEvent");

    private AvroEventCodec() {}

    private static Schema load(String name) {
        try (InputStream in = AvroEventCodec.class.getResourceAsStream("/avro/" + name + ".avsc")) {
            return new Schema.Parser().parse(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] toBytes(TransactionEvent e) {
        GenericRecord amount = new GenericData.Record(TRANSACTION_EVENT.getField("monetaryAmount").schema());
        amount.put("value", e.monetaryAmount().value().toPlainString());
        amount.put("currency", e.monetaryAmount().currency());
        GenericRecord r = new GenericData.Record(TRANSACTION_EVENT);
        r.put("transactionId", e.transactionId());
        r.put("tenantId", e.tenantId());
        r.put("orderId", e.orderId());
        r.put("monetaryAmount", amount);
        r.put("type", new GenericData.EnumSymbol(TRANSACTION_EVENT.getField("type").schema(), e.type().name()));
        r.put("timestamp", micros(e.timestamp()));
        r.put("gateway", e.gateway());
        r.put("errorCode", e.errorCode());
        r.put("region", e.region());
        r.put("messageId", e.messageId());
        r.put("correlationKey", e.correlationKey());
        return write(TRANSACTION_EVENT, r);
    }

    public static TransactionEvent transactionEvent(byte[] data) {
        GenericRecord r = read(TRANSACTION_EVENT, data);
        GenericRecord a = (GenericRecord) r.get("monetaryAmount");
        return new TransactionEvent(str(r, "transactionId"), str(r, "tenantId"), str(r, "orderId"),
                new MonetaryAmount(new BigDecimal(str(a, "value")), str(a, "currency")),
                TransactionEventType.valueOf(str(r, "type")), instant(r.get("timestamp")),
                str(r, "gateway"), str(r, "errorCode"), str(r, "region"),
                str(r, "messageId"), str(r, "correlationKey"));
    }

    public static byte[] toBytes(TransactionFailureEvent e) {
        GenericRecord r = new GenericData.Record(FAILURE_EVENT);
        r.put("transactionId", e.transactionId());
        r.put("tenantId", e.tenantId());
        r.put("orderId", e.orderId());
        r.put("amount", e.amount().toPlainString());
        r.put("currency", e.currency());
        r.put("status", e.status());
        r.put("failureReason", e.failureReason());
        r.put("eventTimestamp", e.eventTimestamp() == null ? null : micros(e.eventTimestamp()));
        r.put("gateway", e.gateway());
        r.put("errorCode", e.errorCode());
        r.put("region", e.region());
        return write(FAILURE_EVENT, r);
    }

    public static TransactionFailureEvent failureEvent(byte[] data) {
        GenericRecord r = read(FAILURE_EVENT, data);
        return new TransactionFailureEvent(str(r, "transactionId"), str(r, "tenantId"), str(r, "orderId"),
                new BigDecimal(str(r, "amount")), str(r, "currency"), str(r, "status"), str(r, "failureReason"),
                r.get("eventTimestamp") == null ? null : instant(r.get("eventTimestamp")),
                str(r, "gateway"), str(r, "errorCode"), str(r, "region"));
    }

    private static long micros(Instant i) {
        return ChronoUnit.MICROS.between(Instant.EPOCH, i);
    }

    private static Instant instant(Object micros) {
        return Instant.EPOCH.plus((Long) micros, ChronoUnit.MICROS);
    }

    private static String str(GenericRecord r, String f) {
        Object v = r.get(f);
        return v == null ? null : v.toString();
    }

    private static byte[] write(Schema s, GenericRecord r) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            var enc = EncoderFactory.get().binaryEncoder(out, null);
            new GenericDatumWriter<GenericRecord>(s).write(r, enc);
            enc.flush();
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static GenericRecord read(Schema s, byte[] data) {
        try {
            BinaryDecoder dec = DecoderFactory.get().binaryDecoder(data, null);
            return new GenericDatumReader<GenericRecord>(s).read(null, dec);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
