package me.stella.common.logging.session;

import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class JsonEncoderTest {

    @Test
    void escapesQuotesBackslashesAndControlCharacters() {
        StringBuilder all = new StringBuilder("q\"b\\s/");
        for (char c = 0; c < 0x20; c++) {
            all.append(c);
        }
        all.append('\u2028').append('\u2029').append("\u00e9\u4e2d");
        String json = JsonEncoder.object().field("v", all.toString()).build();

        assertFalse(json.contains("\n"));
        assertTrue(json.contains("\\\"") && json.contains("\\\\"));
        assertTrue(json.contains("\\b\\t\\n") && json.contains("\\f\\r"));
        assertTrue(json.contains("\\u0000") && json.contains("\\u001f"));
        assertTrue(json.contains("\\u2028") && json.contains("\\u2029"));
        assertEquals(all.toString(), StrictJson.parseObject(json).get("v"));
    }

    @Test
    void nullAndNonFiniteBecomeJsonNull() {
        String json = JsonEncoder.object()
                .field("s", (String) null)
                .field("nan", Double.NaN)
                .field("inf", Double.POSITIVE_INFINITY)
                .field("ninf", Double.NEGATIVE_INFINITY)
                .build();
        Map<String, Object> parsed = StrictJson.parseObject(json);
        assertEquals(4, parsed.size());
        parsed.values().forEach(org.junit.jupiter.api.Assertions::assertNull);
    }

    @Test
    void numbersAndBooleans() {
        String json = JsonEncoder.object()
                .field("l", Long.MIN_VALUE)
                .field("d", 1.5)
                .field("b", true)
                .build();
        assertEquals("{\"l\":-9223372036854775808,\"d\":1.5,\"b\":true}", json);
        assertEquals("{}", JsonEncoder.object().build());
    }

    @Test
    void localeDoesNotAffectDecimals() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);
            String json = JsonEncoder.object().field("d", 1234.5).field("l", 1234567L).build();
            assertEquals("{\"d\":1234.5,\"l\":1234567}", json);
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void strictParserRejectsInvalidJson() {
        assertThrows(IllegalArgumentException.class, () -> StrictJson.parse("{\"a\":1,}"));
        assertThrows(IllegalArgumentException.class, () -> StrictJson.parse("{\"a\":\"x\ny\"}"));
        assertThrows(IllegalArgumentException.class, () -> StrictJson.parse("{\"a\":01}"));
        assertThrows(IllegalArgumentException.class, () -> StrictJson.parse("{\"a\":NaN}"));
        assertThrows(IllegalArgumentException.class, () -> StrictJson.parse("{} x"));
    }

    @Test
    void surrogatesAreEscapedSoTheUtf8WriterNeverRejectsThem() {
        String lone = String.valueOf((char) 0xD800);
        String pair = new String(Character.toChars(0x1F600));
        assertEquals("{\"a\":\"\\ud800\",\"b\":\"\\ud83d\\ude00\"}",
                JsonEncoder.object().field("a", lone).field("b", pair).build());
    }
}
