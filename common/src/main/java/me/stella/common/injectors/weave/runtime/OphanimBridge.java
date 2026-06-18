package me.stella.common.injectors.weave.runtime;

import me.stella.common.monitors.AbstractRecorder;
import me.stella.common.monitors.MonitorType;

public final class OphanimBridge {

    private static volatile AbstractRecorder listenerRecorder;

    private OphanimBridge() {
    }

    public static void initialize() {
        listenerRecorder = AbstractRecorder.getRecorder(MonitorType.LISTENERS);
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
     * @deprecated Legacy probeId-based API. Use {@link #emitListenerTiming} instead.
     */
    @Deprecated(forRemoval = true)
    public static void emit(int probeId, long executionTimeNanos) {
        AbstractRecorder recorder = AbstractRecorder.peekRecorder(MonitorType.LISTENERS);
        if (recorder != listenerRecorder) {
            listenerRecorder = recorder;
        }
        if (recorder != null && probeId > 0 && executionTimeNanos >= 0L) {
            recorder.record(probeId, executionTimeNanos);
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
        
        AbstractRecorder recorder = AbstractRecorder.peekRecorder(MonitorType.LISTENERS);
        if (recorder != listenerRecorder) {
            listenerRecorder = recorder;
        }
        
        if (recorder != null && durationNanos >= 0L) {
            recorder.recordListener(eventClassName, listenerClassName, executorClassName, pluginName, durationNanos);
        }
    }
}
