package me.stella.common.bootstrap;

/**
 * Immutable snapshot of what the current JVM/platform supports. Computed once at runtime start.
 */
public record RuntimeCapabilities(int javaFeature,
                                  boolean jfrAvailable,
                                  boolean preferExecutorSwap,
                                  boolean agentFlagsPresent,
                                  boolean folia) {

    private static final int EXECUTOR_SWAP_CEILING = 26;

    public static RuntimeCapabilities detect() {
        int feature = Runtime.version().feature();
        return new RuntimeCapabilities(
                feature,
                detectJfr(),
                feature < EXECUTOR_SWAP_CEILING,
                detectAgentFlags(),
                false
        );
    }

    private static boolean detectJfr() {
        try {
            Class<?> recorder = Class.forName("jdk.jfr.FlightRecorder");
            return (Boolean) recorder.getMethod("isAvailable").invoke(null);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean detectAgentFlags() {
        try {
            DynamicAttachmentGuard.AttachCapability probe = DynamicAttachmentGuard.probe();
            return probe.javaOk() && probe.allowAttachSelf() && probe.dynamicLoadingFlag();
        } catch (Throwable ignored) {
            return false;
        }
    }

    public String toLogLine() {
        return "java=" + javaFeature
                + " jfr=" + jfrAvailable
                + " preferExecutorSwap=" + preferExecutorSwap
                + " agentFlags=" + agentFlagsPresent
                + " folia=" + folia;
    }
}
