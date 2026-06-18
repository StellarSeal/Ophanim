package me.stella.common.monitors;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SemanticTelemetryFrameTest {
    
    @Test
    void testBasicConstruction() {
        SemanticTelemetryFrame frame = new SemanticTelemetryFrame(
                MonitorType.LISTENERS,
                "org.bukkit.event.block.BlockBreakEvent",
                "com.example.MyListener",
                "org.bukkit.plugin.java.JavaPluginLoader$1",
                "MyPlugin",
                12345L,
                System.nanoTime()
        );
        
        assertEquals(MonitorType.LISTENERS, frame.monitorType());
        assertEquals("org.bukkit.event.block.BlockBreakEvent", frame.eventClassName());
        assertEquals("com.example.MyListener", frame.listenerClassName());
        assertEquals(12345L, frame.durationNanos());
    }
    
    @Test
    void testSanitizedConstruction() {
        SemanticTelemetryFrame frame = SemanticTelemetryFrame.sanitized(
                MonitorType.LISTENERS,
                null,
                "  ",
                "ValidClass",
                "ValidPlugin",
                100L,
                1000L
        );
        
        assertEquals("unknown", frame.eventClassName());
        assertEquals("unknown", frame.listenerClassName());
        assertEquals("ValidClass", frame.executorClassName());
        assertEquals("ValidPlugin", frame.pluginName());
    }
    
    @Test
    void testNullMonitorTypeThrows() {
        assertThrows(IllegalArgumentException.class, () -> {
            new SemanticTelemetryFrame(
                    null,
                    "Event",
                    "Listener",
                    "Executor",
                    "Plugin",
                    100L,
                    1000L
            );
        });
    }
    
    @Test
    void testNegativeDurationThrows() {
        assertThrows(IllegalArgumentException.class, () -> {
            new SemanticTelemetryFrame(
                    MonitorType.LISTENERS,
                    "Event",
                    "Listener",
                    "Executor",
                    "Plugin",
                    -1L,
                    1000L
            );
        });
    }
}
