package me.stella.common.logging;

import org.junit.jupiter.api.Test;

import java.util.logging.Level;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class OphanimLoggerSmokeTest {

    @Test
    void sharedLoggerLogsAndShutsDown() {
        assertDoesNotThrow(() -> {
            OphanimLogger logger = OphanimLogger.shared("Ophanim-Smoke", Level.INFO);
            logger.info("Ophanim logger smoke test passed");
            logger.shutdown();
        });
    }
}
