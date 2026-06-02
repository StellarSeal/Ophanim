package me.stella.common.bootstrap;

import java.util.List;

public final class DynamicAttachmentGuardSmokeTest {

    private DynamicAttachmentGuardSmokeTest() {
    }

    public static void main(String[] args) {
        DynamicAttachmentGuard.ensureReady(
                21,
                "true",
                List.of("-XX:+EnableDynamicAgentLoading")
        );
    }
}
