package me.stella.common.diagnostics;

/**
 * Configuration for statistical diagnostic computation.
 */
public record DiagnosticSettings(
        long snapshotIntervalMillis,
        double spikeRatioThreshold,
        double spikeZScoreThreshold
) {
    
    public static final DiagnosticSettings DEFAULT = new DiagnosticSettings(
            5000L,  // 5 second snapshots
            2.0,    // Spike is >= 2x mean
            3.0     // Spike is >= 3 standard deviations
    );
    
    public DiagnosticSettings {
        if (snapshotIntervalMillis <= 0) {
            throw new IllegalArgumentException("snapshotIntervalMillis must be positive");
        }
        if (spikeRatioThreshold <= 0.0) {
            throw new IllegalArgumentException("spikeRatioThreshold must be positive");
        }
        if (spikeZScoreThreshold <= 0.0) {
            throw new IllegalArgumentException("spikeZScoreThreshold must be positive");
        }
    }
}
