package me.stella.common.bootstrap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RuntimeCapabilitiesTest {

    @Test
    void detectsSaneValues() {
        RuntimeCapabilities capabilities = RuntimeCapabilities.detect();
        assertTrue(capabilities.javaFeature() >= 21);
        assertTrue(capabilities.jfrAvailable());
        assertEquals(capabilities.javaFeature() < 26, capabilities.preferExecutorSwap());
        assertFalse(capabilities.folia());
        assertFalse(capabilities.toLogLine().isBlank());
    }
}
