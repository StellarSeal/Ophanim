package me.stella.common.diagnostics;

import me.stella.common.logging.OphanimLogger;
import me.stella.common.math.MonitorMath;
import me.stella.common.monitors.AbstractRecorder;
import me.stella.common.monitors.MonitorType;
import me.stella.common.monitors.SemanticMetricKey;
import me.stella.common.monitors.TypeBasedRecorder;
import me.stella.common.scheduler.ResilientScheduler;
import me.stella.common.utility.MutableReference;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Asynchronous statistical diagnostic service.
 * 
 * <p>Computes metrics from recorder windows at configurable intervals:
 * <ul>
 *     <li>count</li>
 *     <li>minNanos</li>
 *     <li>maxNanos</li>
 *     <li>meanNanos</li>
 *     <li>p95Nanos (nearest-rank)</li>
 *     <li>spikeCount</li>
 *     <li>lastSpikeNanos</li>
 *     <li>droppedFrames</li>
 * </ul>
 * 
 * <p>All computation happens off the hot path on virtual threads.
 */
public final class StatisticalDiagnosticService implements AutoCloseable {
    
    public static final MutableReference<StatisticalDiagnosticService> SELF = MutableReference.empty();
    
    private final DiagnosticSettings settings;
    private final Map<SemanticMetricKey, DiagnosticMetricSnapshot> latestSnapshots;
    private final Consumer<Map<SemanticMetricKey, DiagnosticMetricSnapshot>> sink;
    private volatile ResilientScheduler.TaskHandle<?> snapshotTask;
    private volatile boolean closed;
    
    public StatisticalDiagnosticService(DiagnosticSettings settings) {
        this(settings, null);
    }

    /**
     * @param sink receives the snapshots computed by each run (never empty), on the computing thread
     */
    public StatisticalDiagnosticService(DiagnosticSettings settings,
                                        Consumer<Map<SemanticMetricKey, DiagnosticMetricSnapshot>> sink) {
        this.sink = sink;
        this.settings = settings != null ? settings : DiagnosticSettings.DEFAULT;
        this.latestSnapshots = new ConcurrentHashMap<>();
        this.closed = false;
    }
    
    public void start(ResilientScheduler scheduler) {
        if (closed) {
            throw new IllegalStateException("Service already closed");
        }
        if (scheduler == null) {
            OphanimLogger.shared().log(Level.WARNING, "Scheduler unavailable, diagnostic service cannot start");
            return;
        }

        Duration interval = Duration.ofMillis(settings.snapshotIntervalMillis());
        snapshotTask = scheduler.scheduleVirtualAtFixedRate(interval, interval, this::computeSnapshot);

        OphanimLogger.shared().log(Level.INFO, "Statistical diagnostic service started with "
                + settings.snapshotIntervalMillis() + "ms interval");
    }
    
    /**
     * Get latest diagnostic snapshots.
     * 
     * @return immutable copy of latest snapshots
     */
    public Map<SemanticMetricKey, DiagnosticMetricSnapshot> snapshot() {
        return Map.copyOf(latestSnapshots);
    }
    
    /**
     * Force immediate snapshot computation.
     * 
     * <p>Normally called asynchronously by scheduled task, but can be called
     * explicitly for shutdown or on-demand diagnostics.
     */
    public void computeSnapshot() {
        if (closed) {
            return;
        }
        
        try {
            AbstractRecorder listenerRecorder = AbstractRecorder.peekRecorder(MonitorType.LISTENERS);
            if (!(listenerRecorder instanceof TypeBasedRecorder typedRecorder)) {
                return;
            }
            
            long droppedFrames = typedRecorder.getDroppedFrames();
            Map<SemanticMetricKey, long[]> windows = typedRecorder.snapshotSemanticSamples();
            long computedAt = System.currentTimeMillis();
            
            Map<SemanticMetricKey, DiagnosticMetricSnapshot> computed = new HashMap<>();
            for (Map.Entry<SemanticMetricKey, long[]> entry : windows.entrySet()) {
                SemanticMetricKey key = entry.getKey();
                DiagnosticMetricSnapshot metric = computeMetrics(key, entry.getValue(), droppedFrames, computedAt);
                latestSnapshots.put(key, metric);
                computed.put(key, metric);
            }
            if (sink != null && !computed.isEmpty()) {
                sink.accept(computed);
            }
        } catch (Exception e) {
            OphanimLogger.shared().log(Level.WARNING, "Diagnostic snapshot computation failed", e);
        }
    }
    
    private DiagnosticMetricSnapshot computeMetrics(
            SemanticMetricKey key,
            long[] samples,
            long droppedFrames,
            long computedAt
    ) {
        if (samples.length == 0) {
            return new DiagnosticMetricSnapshot(
                    key, 0, 0, 0, 0.0, 0, 0, 0, droppedFrames, computedAt
            );
        }
        
        long count = samples.length;
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        double sum = 0.0D;

        for (long sample : samples) {
            if (sample < min) min = sample;
            if (sample > max) max = sample;
            sum += sample;
        }

        double mean = sum / count;
        long p95 = computeP95(samples);
        
        double stddev = standardDeviation(samples, mean);
        SpikeStats spikes = computeSpikes(samples, mean, stddev);
        
        return new DiagnosticMetricSnapshot(
                key,
                count,
                min,
                max,
                mean,
                p95,
                spikes.count,
                spikes.lastValue,
                droppedFrames,
                computedAt
        );
    }
    
    /**
     * Compute 95th percentile using nearest-rank method.
     * 
     * <p>rank = ceil(0.95 * n) - 1, clamped to [0, n-1]
     */
    private long computeP95(long[] samples) {
        if (samples.length == 0) {
            return 0;
        }

        long[] sorted = samples.clone();
        Arrays.sort(sorted);

        int n = sorted.length;
        int rank = (int) Math.ceil(0.95 * n) - 1;
        rank = Math.max(0, Math.min(rank, n - 1));

        return sorted[rank];
    }

    private static double standardDeviation(long[] samples, double mean) {
        if (samples.length < 2) {
            return 0.0D;
        }
        double sumSquares = 0.0D;
        for (long sample : samples) {
            double delta = sample - mean;
            sumSquares += delta * delta;
        }
        return Math.sqrt(sumSquares / (samples.length - 1));
    }
    
    /**
     * Compute spike statistics.
     * 
     * <p>A spike is defined as:
     * <ul>
     *     <li>sample &gt; 0</li>
     *     <li>mean &gt; 0</li>
     *     <li>sample / mean &gt;= spikeRatioThreshold (default 2.0)</li>
     *     <li>zScore(sample, mean, stddev) &gt;= spikeZScoreThreshold (default 3.0)</li>
     * </ul>
     */
    private SpikeStats computeSpikes(long[] samples, double mean, double stddev) {
        long spikeCount = 0;
        long lastSpike = 0;
        
        for (long sample : samples) {
            if (MonitorMath.isOutlier(
                    sample,
                    mean,
                    stddev,
                    settings.spikeRatioThreshold(),
                    settings.spikeZScoreThreshold()
            )) {
                spikeCount++;
                lastSpike = sample;
            }
        }
        
        return new SpikeStats(spikeCount, lastSpike);
    }
    
    @Override
    public void close() {
        if (closed) {
            return;
        }

        ResilientScheduler.TaskHandle<?> task = snapshotTask;
        if (task != null) {
            task.cancel();
            snapshotTask = null;
        }

        // Final snapshot before marking closed (computeSnapshot is a no-op once closed)
        computeSnapshot();

        closed = true;
        
        OphanimLogger.shared().log(Level.INFO, "Statistical diagnostic service closed");
    }
    
    private record SpikeStats(long count, long lastValue) {}
}
