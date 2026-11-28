package io.reconguard.common.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;

/** {@link MaskingConverter} plus JSON string escaping, for use inside a JSON pattern encoder. */
public class JsonMaskingConverter extends MaskingConverter {

    @Override
    protected String transform(ILoggingEvent event, String in) {
        String masked = super.transform(event, in);
        return masked == null ? null : escape(masked);
    }

    static String escape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
