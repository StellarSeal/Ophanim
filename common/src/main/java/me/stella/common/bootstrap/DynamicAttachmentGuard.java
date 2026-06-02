package me.stella.common.bootstrap;

import java.lang.management.ManagementFactory;
import java.util.List;

public final class DynamicAttachmentGuard {

    private static final int MINIMUM_JAVA_FEATURE_VERSION = 21;
    private static final String SELF_ATTACH_PROPERTY = "jdk.attach.allowAttachSelf";
    private static final String ENABLE_DYNAMIC_LOADING_FLAG = "-XX:+EnableDynamicAgentLoading";

    private DynamicAttachmentGuard() {
    }

    public static void ensureReady() {
        ensureReady(Runtime.version().feature(), System.getProperty(SELF_ATTACH_PROPERTY),
                ManagementFactory.getRuntimeMXBean().getInputArguments());
    }

    static void ensureReady(int javaFeatureVersion, String allowAttachSelfValue, List<String> jvmArguments) {
        StringBuilder errors = new StringBuilder();

        if (javaFeatureVersion < MINIMUM_JAVA_FEATURE_VERSION) {
            errors.append(" - Unsupported Java runtime: Java ")
                    .append(javaFeatureVersion)
                    .append(" (Java ")
                    .append(MINIMUM_JAVA_FEATURE_VERSION)
                    .append("+ is required)\n");
        }

        if (!"true".equals(allowAttachSelfValue)) {
            errors.append(" - Missing Property: -Djdk.attach.allowAttachSelf=true\n");
        }

        if (jvmArguments == null || !jvmArguments.contains(ENABLE_DYNAMIC_LOADING_FLAG)) {
            errors.append(" - Missing Flag: -XX:+EnableDynamicAgentLoading\n");
        }

        if (!errors.isEmpty()) {
            throw new IllegalStateException("Dynamic Attachment Refused: Missing JVM Configuration\n"
                    + errors
                    + "\nTo fix, start the JVM with: java -Djdk.attach.allowAttachSelf=true -XX:+EnableDynamicAgentLoading -jar your-application.jar");
        }
    }
}
