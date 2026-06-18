package me.stella.common.diagnostics;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DiagnosticSettingsTest {
    
    @Test
    void testDefaultSettings() {
        DiagnosticSettings settings = DiagnosticSettings.DEFAULT;
        
        assertTrue(settings.snapshotIntervalMillis() > 0);
        assertTrue(settings.spikeRatioThreshold() > 0);
        assertTrue(settings.spikeZScoreThreshold() > 0);
        assertEquals(5000L, settings.snapshotIntervalMillis());
        assertEquals(2.0, settings.spikeRatioThreshold());
        assertEquals(3.0, settings.spikeZScoreThreshold());
    }
    
    @Test
    void testCustomSettings() {
        DiagnosticSettings settings = new DiagnosticSettings(1000L, 1.5, 2.5);
        
        assertEquals(1000L, settings.snapshotIntervalMillis());
        assertEquals(1.5, settings.spikeRatioThreshold());
        assertEquals(2.5, settings.spikeZScoreThreshold());
    }
    
    @Test
    void testInvalidIntervalThrows() {
        assertThrows(IllegalArgumentException.class, () -> {
            new DiagnosticSettings(0L, 2.0, 3.0);
        });
        
        assertThrows(IllegalArgumentException.class, () -> {
            new DiagnosticSettings(-1000L, 2.0, 3.0);
        });
    }
    
    @Test
    void testInvalidThresholdsThrow() {
        assertThrows(IllegalArgumentException.class, () -> {
            new DiagnosticSettings(1000L, 0.0, 3.0);
        });
        
        assertThrows(IllegalArgumentException.class, () -> {
            new DiagnosticSettings(1000L, 2.0, -1.0);
        });
    }
}
