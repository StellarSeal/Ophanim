package me.stella.common.monitors;

/**
 * Immutable semantic telemetry frame for off-thread aggregation, diagnostics, and logging.
 * 
 * <p>This record is NOT allocated in hot paths. It is constructed asynchronously
 * from primitive ring buffer slots during drain or snapshot operations.
 */
public record SemanticTelemetryFrame(
        MonitorType monitorType,
        String eventClassName,
        String listenerClassName,
        String executorClassName,
        String pluginName,
        long durationNanos,
        long observedAtNanos
) {
    
    public SemanticTelemetryFrame {
        if (monitorType == null) {
            throw new IllegalArgumentException("monitorType must not be null");
        }
        if (durationNanos < 0) {
            throw new IllegalArgumentException("durationNanos must be non-negative");
        }
        if (observedAtNanos < 0) {
            throw new IllegalArgumentException("observedAtNanos must be non-negative");
        }
    }
    
    /**
     * Sanitize null strings to "unknown" for defensive consistency.
     */
    public static SemanticTelemetryFrame sanitized(
            MonitorType monitorType,
            String eventClassName,
            String listenerClassName,
            String executorClassName,
            String pluginName,
            long durationNanos,
            long observedAtNanos
    ) {
        return new SemanticTelemetryFrame(
                monitorType,
                sanitize(eventClassName),
                sanitize(listenerClassName),
                sanitize(executorClassName),
                sanitize(pluginName),
                durationNanos,
                observedAtNanos
        );
    }
    
    private static String sanitize(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }
}
