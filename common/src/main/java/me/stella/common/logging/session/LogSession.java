package me.stella.common.logging.session;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Immutable session identifier.
 * 
 * <p>Format: {@code YYYY-MM-DDTHH-MM-SSZ_<6-char-hex>}
 * <p>Example: {@code 2026-06-18T09-15-30Z_6f3a2c}
 */
public record LogSession(String sessionId, long startedAtMillis) {
    
    private static final DateTimeFormatter SESSION_ID_FORMATTER = 
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH-mm-ss'Z'").withZone(ZoneOffset.UTC);
    
    public LogSession {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be null or blank");
        }
        if (startedAtMillis <= 0) {
            throw new IllegalArgumentException("startedAtMillis must be positive");
        }
    }
    
    public static LogSession create() {
        long now = System.currentTimeMillis();
        String timestamp = SESSION_ID_FORMATTER.format(Instant.ofEpochMilli(now));
        String randomSuffix = generateRandomSuffix();
        String sessionId = timestamp + "_" + randomSuffix;
        return new LogSession(sessionId, now);
    }
    
    private static String generateRandomSuffix() {
        int random = ThreadLocalRandom.current().nextInt(0x1000000); // 24 bits
        String hex = Integer.toHexString(random);
        return "000000".substring(hex.length()) + hex;
    }
}
