package me.stella.common.monitors;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SemanticMetricKeyTest {
    
    @Test
    void testBasicConstruction() {
        SemanticMetricKey key = new SemanticMetricKey(
                MonitorType.LISTENERS,
                "EventClass",
                "ListenerClass",
                "ExecutorClass",
                "PluginName"
        );
        
        assertEquals(MonitorType.LISTENERS, key.monitorType());
        assertEquals("EventClass", key.primary());
        assertEquals("ListenerClass", key.secondary());
        assertEquals("ExecutorClass", key.tertiary());
        assertEquals("PluginName", key.quaternary());
    }
    
    @Test
    void testListenerFactory() {
        SemanticMetricKey key = SemanticMetricKey.listener(
                "org.bukkit.event.block.BlockBreakEvent",
                "com.example.MyListener",
                "org.bukkit.plugin.java.JavaPluginLoader$1",
                "MyPlugin"
        );
        
        assertEquals(MonitorType.LISTENERS, key.monitorType());
        assertEquals("org.bukkit.event.block.BlockBreakEvent", key.primary());
    }
    
    @Test
    void testSanitization() {
        SemanticMetricKey key = new SemanticMetricKey(
                MonitorType.LISTENERS,
                null,
                "  ",
                "Valid",
                "   "
        );
        
        assertEquals("unknown", key.primary());
        assertEquals("unknown", key.secondary());
        assertEquals("Valid", key.tertiary());
        assertEquals("unknown", key.quaternary());
    }
    
    @Test
    void testEquality() {
        SemanticMetricKey key1 = SemanticMetricKey.listener("A", "B", "C", "D");
        SemanticMetricKey key2 = SemanticMetricKey.listener("A", "B", "C", "D");
        SemanticMetricKey key3 = SemanticMetricKey.listener("A", "B", "C", "E");
        
        assertEquals(key1, key2);
        assertNotEquals(key1, key3);
        assertEquals(key1.hashCode(), key2.hashCode());
    }
}
