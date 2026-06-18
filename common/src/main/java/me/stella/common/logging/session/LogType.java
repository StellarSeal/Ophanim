package me.stella.common.logging.session;

/**
 * Log type enumeration for session-based logging.
 */
public enum LogType {
    SESSION_METADATA("metadata"),
    TELEMETRY("telemetry"),
    DIAGNOSTICS("diagnostics"),
    LIFECYCLE("lifecycle");
    
    private final String directoryName;
    
    LogType(String directoryName) {
        this.directoryName = directoryName;
    }
    
    public String directoryName() {
        return directoryName;
    }
}
