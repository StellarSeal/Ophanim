package me.stella.common.bootstrap;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class DynamicAttachmentGuardSmokeTest {

    @Test
    void ensureReadyAcceptsValidConfiguration() {
        assertDoesNotThrow(() -> DynamicAttachmentGuard.ensureReady(
                21,
                "true",
                List.of("-XX:+EnableDynamicAgentLoading")
        ));
    }
}
