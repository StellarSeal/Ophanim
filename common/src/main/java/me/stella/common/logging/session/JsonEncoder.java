package me.stella.common.logging.session;

/**
 * Minimal single-object JSON encoder (RFC 8259) for JSON Lines records.
 *
 * <p>Locale independent: numbers go through {@link Long#toString(long)} and {@link Double#toString(double)}.
 * Non-finite doubles are written as {@code null}. Not thread-safe; one instance per record.
 */
public final class JsonEncoder {

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final StringBuilder out = new StringBuilder(256);
    private boolean first = true;

    private JsonEncoder() {
        out.append('{');
    }

    public static JsonEncoder object() {
        return new JsonEncoder();
    }

    public JsonEncoder field(String name, String value) {
        key(name);
        if (value == null) {
            out.append("null");
        } else {
            appendString(out, value);
        }
        return this;
    }

    public JsonEncoder field(String name, long value) {
        key(name);
        out.append(Long.toString(value));
        return this;
    }

    public JsonEncoder field(String name, double value) {
        key(name);
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            out.append("null");
        } else {
            out.append(Double.toString(value));
        }
        return this;
    }

    public JsonEncoder field(String name, boolean value) {
        key(name);
        out.append(value);
        return this;
    }

    /** Finishes the object. The encoder must not be used afterwards. */
    public String build() {
        return out.append('}').toString();
    }

    @Override
    public String toString() {
        return out + "}";
    }

    private void key(String name) {
        if (!first) {
            out.append(',');
        }
        first = false;
        appendString(out, name);
        out.append(':');
    }

    static void appendString(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0, n = value.length(); i < n; i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    // Surrogates are escaped too: an unpaired one would make the UTF-8 file writer throw.
                    if (c < 0x20 || c == '\u2028' || c == '\u2029' || Character.isSurrogate(c)) {
                        sb.append("\\u")
                                .append(HEX[(c >> 12) & 0xF])
                                .append(HEX[(c >> 8) & 0xF])
                                .append(HEX[(c >> 4) & 0xF])
                                .append(HEX[c & 0xF]);
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }
}
