package io.reconguard.common.schema;

import io.reconguard.common.event.TransactionFailureEvent;
import io.reconguard.common.model.TransactionEvent;
import org.apache.avro.Schema;
import org.apache.avro.SchemaCompatibility;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * G3.5 CI gate. Schemas in {@code src/main/resources/avro} must stay BACKWARD compatible with every frozen baseline in
 * {@code src/test/resources/avro/baseline} (a consumer on the new schema can read data written with any baseline),
 * and must carry exactly the fields of the Java records. To evolve: add a field with a default, copy the previous
 * schema to a new baseline file (never edit an existing baseline).
 */
class SchemaCompatibilityTest {

    private static Schema current(String name) throws IOException {
        try (InputStream in = SchemaCompatibilityTest.class.getResourceAsStream("/avro/" + name + ".avsc")) {
            return new Schema.Parser().parse(in);
        }
    }

    private static void assertBackwardCompatibleWithBaselines(String name) throws Exception {
        Schema reader = current(name);
        Path dir = Paths.get(SchemaCompatibilityTest.class.getResource("/avro/baseline").toURI());
        int checked = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, name + ".v*.avsc")) {
            for (Path f : files) {
                Schema writer = new Schema.Parser().parse(Files.readString(f));
                var result = SchemaCompatibility.checkReaderWriterCompatibility(reader, writer).getType();
                assertThat(result).as("current %s must read data written with %s", name, f.getFileName())
                        .isEqualTo(SchemaCompatibility.SchemaCompatibilityType.COMPATIBLE);
                checked++;
            }
        }
        assertThat(checked).as("at least one baseline for " + name).isGreaterThan(0);
    }

    private static Set<String> components(Class<?> record) {
        return Arrays.stream(record.getRecordComponents()).map(RecordComponent::getName).collect(Collectors.toSet());
    }

    private static Set<String> fields(Schema s) {
        return s.getFields().stream().map(Schema.Field::name).collect(Collectors.toSet());
    }

    @Test
    void transactionEventIsBackwardCompatible() throws Exception {
        assertBackwardCompatibleWithBaselines("TransactionEvent");
    }

    @Test
    void transactionFailureEventIsBackwardCompatible() throws Exception {
        assertBackwardCompatibleWithBaselines("TransactionFailureEvent");
    }

    @Test
    void schemasMatchJavaRecords() throws Exception {
        assertThat(fields(current("TransactionEvent"))).isEqualTo(new HashSet<>(components(TransactionEvent.class)));
        assertThat(fields(current("TransactionFailureEvent")))
                .isEqualTo(new HashSet<>(components(TransactionFailureEvent.class)));
    }

    @Test
    void checkerRejectsAnAddedFieldWithoutDefault() throws Exception {
        Schema writer = current("TransactionEvent");
        String broken = Files.readString(Paths.get(
                SchemaCompatibilityTest.class.getResource("/avro/TransactionEvent.avsc").toURI()))
                .replace("\"fields\": [", "\"fields\": [{\"name\": \"newRequired\", \"type\": \"string\"},");
        Schema reader = new Schema.Parser().parse(broken);

        assertThat(SchemaCompatibility.checkReaderWriterCompatibility(reader, writer).getType())
                .isEqualTo(SchemaCompatibility.SchemaCompatibilityType.INCOMPATIBLE);
    }
}
