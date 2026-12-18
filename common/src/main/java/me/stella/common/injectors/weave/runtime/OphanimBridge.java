package me.stella.common.injectors.weave.runtime;

public final class OphanimBridge {

    private OphanimBridge() {
    }

    public static void initialize() {
        // Deep Mode is off in v1: there is no sink yet (Phase 3 adds the bootstrap-visible one), so emits are no-ops.
    }

    public static boolean isRecording() {
        return WeaveRuntimeFlags.recording();
    }

    public static void setRecording(boolean recording) {
        WeaveRuntimeFlags.recording(recording);
    }

    public static long listenerTimingStart() {
        if (!WeaveRuntimeFlags.recording()) {
            return 0L;
        }
        return System.nanoTime();
    }

    public static void listenerTimingAfter(long start) {
        if (start == 0L) {
            return;
        }
    }

    /**
     * Emit listener timing telemetry with semantic string attributes.
     * 
     * <p>This method is allocation-free and suitable for hot-path bytecode injection.
     * All string parameters must be constants, interned strings, or stable field references
     * assigned once during setup.
     * 
     * @param eventClassName full JVM class name of the event, e.g. "org.bukkit.event.block.BlockBreakEvent"
     * @param listenerClassName full JVM class name of the listener/handler
     * @param executorClassName full JVM class name of the executor
     * @param pluginName plugin name string
     * @param durationNanos measured execution duration in nanoseconds
     */
    public static void emitListenerTiming(
            String eventClassName,
            String listenerClassName,
            String executorClassName,
            String pluginName,
            long durationNanos
    ) {
        if (!WeaveRuntimeFlags.recording()) {
            return;
        }
        // No-op sink until Deep Mode (Phase 3).
    }
}
