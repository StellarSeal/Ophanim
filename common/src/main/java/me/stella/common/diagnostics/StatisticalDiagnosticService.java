package me.stella.common.diagnostics;

import me.stella.common.logging.OphanimLogger;
import me.stella.common.math.MonitorMath;
import me.stella.common.monitors.AbstractRecorder;
import me.stella.common.monitors.MonitorType;
import me.stella.common.monitors.SemanticMetricKey;
import me.stella.common.monitors.TypeBasedRecorder;
import me.stella.common.scheduler.ExecutionThreadType;
import me.stella.common.scheduler.ResilientScheduler;
import me.stella.common.scheduler.TaskDispatcher;
import me.stella.common.scheduler.TaskHandle;
import me.stella.common.utility.MutableReference;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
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
    private volatile TaskHandle<?> snapshotTask;
    private volatile boolean closed;
    
    public StatisticalDiagnosticService(DiagnosticSettings settings) {
        this.settings = settings != null ? settings : DiagnosticSettings.DEFAULT;
        this.latestSnapshots = new ConcurrentHashMap<>();
        this.closed = false;
    }
    
    public void start() {
        if (closed) {
            throw new IllegalStateException("Service already closed");
        }
        
        TaskDispatcher dispatcher = TaskDispatcher.SELF.get();
        if (dispatcher == null) {
            OphanimLogger.shared().log(Level.WARNING, "TaskDispatcher unavailable, diagnostic service cannot start");
            return;
        }
        
        ResilientScheduler scheduler = new ResilientScheduler(dispatcher);
        snapshotTask = scheduler.scheduleAtFixedRate(
                ExecutionThreadType.VIRTUAL,
                this::computeSnapshot,
                settings.snapshotIntervalMillis(),
                settings.snapshotIntervalMillis()
        );
        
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
            Map<SemanticMetricKey, TypeBasedRecorder.StatisticsWindow> windows = typedRecorder.snapshotSemanticWindows();
            long computedAt = System.currentTimeMillis();
            
            for (Map.Entry<SemanticMetricKey, TypeBasedRecorder.StatisticsWindow> entry : windows.entrySet()) {
                SemanticMetricKey key = entry.getKey();
                TypeBasedRecorder.StatisticsWindow window = entry.getValue();
                
                DiagnosticMetricSnapshot metric = computeMetrics(key, window, droppedFrames, computedAt);
                latestSnapshots.put(key, metric);
            }
        } catch (Exception e) {
            OphanimLogger.shared().log(Level.WARNING, "Diagnostic snapshot computation failed", e);
        }
    }
    
    private DiagnosticMetricSnapshot computeMetrics(
            SemanticMetricKey key,
            TypeBasedRecorder.StatisticsWindow window,
            long droppedFrames,
            long computedAt
    ) {
        Collection<Long> samples = window.asCollection();
        if (samples.isEmpty()) {
            return new DiagnosticMetricSnapshot(
                    key, 0, 0, 0, 0.0, 0, 0, 0, droppedFrames, computedAt
            );
        }
        
        long count = samples.size();
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        
        for (Long sample : samples) {
            if (sample < min) min = sample;
            if (sample > max) max = sample;
        }
        
        double mean = MonitorMath.mean(samples);
        long p95 = computeP95(samples);
        
        double stddev = MonitorMath.standardDeviation(samples, mean);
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
    private long computeP95(Collection<Long> samples) {
        if (samples.isEmpty()) {
            return 0;
        }
        
        List<Long> sorted = new ArrayList<>(samples);
        Collections.sort(sorted);
        
        int n = sorted.size();
        int rank = (int) Math.ceil(0.95 * n) - 1;
        rank = Math.max(0, Math.min(rank, n - 1));
        
        return sorted.get(rank);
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
    private SpikeStats computeSpikes(Collection<Long> samples, double mean, double stddev) {
        long spikeCount = 0;
        long lastSpike = 0;
        
        for (Long sample : samples) {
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
        
        closed = true;
        
        if (snapshotTask != null) {
            snapshotTask.cancel();
            snapshotTask = null;
        }
        
        // Final snapshot before shutdown
        computeSnapshot();
        
        OphanimLogger.shared().log(Level.INFO, "Statistical diagnostic service closed");
    }
    
    private record SpikeStats(long count, long lastValue) {}
}
