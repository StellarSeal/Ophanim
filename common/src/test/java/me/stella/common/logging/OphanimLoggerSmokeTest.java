package me.stella.common.logging;

import java.util.logging.Level;

public final class OphanimLoggerSmokeTest {

    private OphanimLoggerSmokeTest() {
    }

    public static void main(String[] args) {
        OphanimLogger logger = OphanimLogger.shared("Ophanim-Smoke", Level.INFO);
        logger.info("Ophanim logger smoke test passed");
        logger.shutdown();
    }
}
