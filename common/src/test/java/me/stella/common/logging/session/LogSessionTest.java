package me.stella.common.logging.session;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LogSessionTest {
    
    @Test
    void testCreateSession() {
        LogSession session = LogSession.create();
        
        assertNotNull(session.sessionId());
        assertTrue(session.sessionId().contains("_"));
        assertTrue(session.sessionId().matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}-\\d{2}-\\d{2}Z_[0-9a-f]{6}"));
        assertTrue(session.startedAtMillis() > 0);
    }
    
    @Test
    void testSessionIdFormat() {
        LogSession session = LogSession.create();
        String id = session.sessionId();
        
        // Format: YYYY-MM-DDTHH-MM-SSZ_xxxxxx
        String[] parts = id.split("_");
        assertEquals(2, parts.length);
        assertEquals(6, parts[1].length()); // 6-char hex suffix
    }
    
    @Test
    void testMultipleSessionsHaveDifferentIds() {
        LogSession session1 = LogSession.create();
        LogSession session2 = LogSession.create();
        
        // Random suffix should make these different (with very high probability)
        assertNotEquals(session1.sessionId(), session2.sessionId());
    }
    
    @Test
    void testInvalidConstructorArgs() {
        assertThrows(IllegalArgumentException.class, () -> {
            new LogSession(null, 1000L);
        });
        
        assertThrows(IllegalArgumentException.class, () -> {
            new LogSession("  ", 1000L);
        });
        
        assertThrows(IllegalArgumentException.class, () -> {
            new LogSession("valid-id", 0L);
        });
    }
}
