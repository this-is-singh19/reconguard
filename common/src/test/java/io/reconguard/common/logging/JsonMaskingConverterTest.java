package io.reconguard.common.logging;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;

class JsonMaskingConverterTest {

    private final JsonMaskingConverter converter = new JsonMaskingConverter();

    @Test
    void masksAndEscapes() {
        String out = converter.transform(null, "a \"q\"\nmail x@example.com");
        assertThat(out).isEqualTo("a \\\"q\\\"\\nmail [MASKED]");
    }

    @Test
    void traceIdDerivedFromTraceparent() {
        String tp = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        try (TransactionMdc ignored = TransactionMdc.open("t1", "o1", "x1", null, tp.getBytes())) {
            assertThat(MDC.get("traceId")).isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        }
        assertThat(MDC.get("traceId")).isNull();
    }
}
