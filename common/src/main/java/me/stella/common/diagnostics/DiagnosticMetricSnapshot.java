package me.stella.common.diagnostics;

import me.stella.common.monitors.SemanticMetricKey;

/**
 * Immutable statistical diagnostic snapshot for a semantic metric key.
 * 
 * <p>Computed asynchronously in diagnostic service, never on hot paths.
 */
public record DiagnosticMetricSnapshot(
        SemanticMetricKey key,
        long count,
        long minNanos,
        long maxNanos,
        double meanNanos,
        long p95Nanos,
        long spikeCount,
        long lastSpikeNanos,
        long droppedFrames,
        long computedAtMillis
) {
    
    public DiagnosticMetricSnapshot {
        if (key == null) {
            throw new IllegalArgumentException("key must not be null");
        }
        if (count < 0) {
            throw new IllegalArgumentException("count must be non-negative");
        }
        if (droppedFrames < 0) {
            throw new IllegalArgumentException("droppedFrames must be non-negative");
        }
        if (spikeCount < 0) {
            throw new IllegalArgumentException("spikeCount must be non-negative");
        }
    }
}
