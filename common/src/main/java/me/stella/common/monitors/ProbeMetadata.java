package me.stella.common.monitors;

/**
 * Parsed, allocation-free-to-read description of the relation represented by a probe id.
 *
 * <p>The instrumentation path can continue to emit only the integer probe id while the richer
 * class names are registered once during setup for logging, inspectors, or socket broadcasts.</p>
 * 
 * @deprecated Legacy probe ID metadata. Use {@link SemanticTelemetryFrame} and {@link SemanticMetricKey} instead.
 */
@Deprecated(forRemoval = true)
public record ProbeMetadata(
        String eventClassName,
        String eventSimpleName,
        String handlerClassName,
        String handlerSimpleName
) {

    private static final String UNKNOWN = "unknown";

    public ProbeMetadata {
        eventClassName = sanitize(eventClassName);
        eventSimpleName = sanitize(eventSimpleName);
        handlerClassName = sanitize(handlerClassName);
        handlerSimpleName = sanitize(handlerSimpleName);
    }

    public static ProbeMetadata fromClasses(Class<?> eventClass, Class<?> handlerClass) {
        return new ProbeMetadata(
                className(eventClass),
                simpleClassName(eventClass),
                className(handlerClass),
                simpleClassName(handlerClass)
        );
    }

    public static ProbeMetadata fromClassNames(String eventClassName, String handlerClassName) {
        return new ProbeMetadata(
                eventClassName,
                deriveSimpleName(eventClassName),
                handlerClassName,
                deriveSimpleName(handlerClassName)
        );
    }

    public static ProbeMetadata fromClassNames(
            String eventClassName,
            String eventSimpleName,
            String handlerClassName,
            String handlerSimpleName
    ) {
        return new ProbeMetadata(
                eventClassName,
                simpleNameOrDerived(eventSimpleName, eventClassName),
                handlerClassName,
                simpleNameOrDerived(handlerSimpleName, handlerClassName)
        );
    }

    public String eventLabel() {
        return eventSimpleName;
    }

    public String handlerLabel() {
        return handlerSimpleName;
    }

    private static String className(Class<?> type) {
        return type == null ? UNKNOWN : type.getName();
    }

    private static String simpleClassName(Class<?> type) {
        if (type == null) {
            return UNKNOWN;
        }

        String simpleName = type.getSimpleName();
        return simpleName == null || simpleName.isBlank() ? type.getName() : simpleName;
    }

    private static String deriveSimpleName(String className) {
        String sanitized = sanitize(className);
        if (UNKNOWN.equals(sanitized)) {
            return UNKNOWN;
        }

        int packageSeparator = sanitized.lastIndexOf('.');
        int innerClassSeparator = sanitized.lastIndexOf('$');
        int separator = Math.max(packageSeparator, innerClassSeparator);
        return separator < 0 ? sanitized : sanitized.substring(separator + 1);
    }

    private static String simpleNameOrDerived(String simpleName, String className) {
        return simpleName == null || simpleName.isBlank() ? deriveSimpleName(className) : simpleName;
    }

    private static String sanitize(String value) {
        return value == null || value.isBlank() ? UNKNOWN : value;
    }
}
