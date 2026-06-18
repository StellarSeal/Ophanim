package me.stella.common.monitors;

/**
 * Immutable semantic key for aggregating telemetry statistics.
 * 
 * <p>This key is constructed asynchronously in the drain/diagnostic layer,
 * never in hot recording paths.
 * 
 * <p>For listener timing:
 * <ul>
 *     <li>primary = eventClassName</li>
 *     <li>secondary = listenerClassName</li>
 *     <li>tertiary = executorClassName</li>
 *     <li>quaternary = pluginName</li>
 * </ul>
 */
public record SemanticMetricKey(
        MonitorType monitorType,
        String primary,
        String secondary,
        String tertiary,
        String quaternary
) {
    
    public SemanticMetricKey {
        if (monitorType == null) {
            throw new IllegalArgumentException("monitorType must not be null");
        }
        primary = sanitize(primary);
        secondary = sanitize(secondary);
        tertiary = sanitize(tertiary);
        quaternary = sanitize(quaternary);
    }
    
    public static SemanticMetricKey listener(
            String eventClassName,
            String listenerClassName,
            String executorClassName,
            String pluginName
    ) {
        return new SemanticMetricKey(
                MonitorType.LISTENERS,
                eventClassName,
                listenerClassName,
                executorClassName,
                pluginName
        );
    }
    
    private static String sanitize(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }
}
