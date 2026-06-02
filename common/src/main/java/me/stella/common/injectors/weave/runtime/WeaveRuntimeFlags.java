package me.stella.common.injectors.weave.runtime;

public final class WeaveRuntimeFlags {

    private static volatile boolean recording;
    private static volatile boolean strictMode;
    private static volatile boolean debugMode;

    private WeaveRuntimeFlags() {
    }

    public static boolean recording() {
        return recording;
    }

    public static void recording(boolean recording) {
        WeaveRuntimeFlags.recording = recording;
    }

    public static boolean strictMode() {
        return strictMode;
    }

    public static void strictMode(boolean strictMode) {
        WeaveRuntimeFlags.strictMode = strictMode;
    }

    public static boolean debugMode() {
        return debugMode;
    }

    public static void debugMode(boolean debugMode) {
        WeaveRuntimeFlags.debugMode = debugMode;
    }
}
