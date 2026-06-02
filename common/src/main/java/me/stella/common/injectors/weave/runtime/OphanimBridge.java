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

    public static void emit(int probeId, long executionTimeNanos) {
        AbstractRecorder recorder = AbstractRecorder.peekRecorder(MonitorType.LISTENERS);
        if (recorder != listenerRecorder) {
            listenerRecorder = recorder;
        }
        if (recorder != null && probeId > 0 && executionTimeNanos >= 0L) {
            recorder.record(probeId, executionTimeNanos);
        }
    }
}
