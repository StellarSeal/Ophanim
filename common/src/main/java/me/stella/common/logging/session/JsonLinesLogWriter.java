package me.stella.common.logging.session;

import me.stella.common.diagnostics.DiagnosticMetricSnapshot;
import me.stella.common.logging.OphanimLogger;
import me.stella.common.monitors.SemanticTelemetryFrame;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

/**
 * Asynchronous JSON Lines log writer.
 *
 * <p>Producers only enqueue; a single writer thread owns the {@link BufferedWriter} until it has exited.
 * {@link #close()} lets the writer drain the queue without interrupting it. Every record that is not
 * written is counted as dropped, so {@code written + dropped == attempted} once the writer is closed.
 * Drop summaries are logged by the writer thread, at most once per minute, never per record.
 */
public final class JsonLinesLogWriter implements AutoCloseable {

    private static final int QUEUE_CAPACITY = 16384;
    private static final int AUTO_FLUSH_THRESHOLD = 100;
    private static final long POLL_MILLIS = 50L;
    private static final long CLOSE_JOIN_MILLIS = 5000L;
    private static final long SUMMARY_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(60);

    private final Path logFile;
    private final BlockingQueue<String> queue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicBoolean closing = new AtomicBoolean(false);
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private final Thread writerThread;
    // Set by the writer thread before its final drain; producers that see it retract their record.
    private volatile boolean terminated;
    private volatile boolean flushRequested;
    private volatile boolean aborted;

    public JsonLinesLogWriter(Path logFile) throws IOException {
        this.logFile = logFile;
        Files.createDirectories(logFile.toAbsolutePath().getParent());
        BufferedWriter writer = Files.newBufferedWriter(logFile, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        this.writerThread = Thread.ofVirtual()
                .name("ophanim-jsonl-writer-" + logFile.getFileName())
                .unstarted(() -> writerLoop(writer));
        this.writerThread.start();
    }

    public void writeTelemetry(SemanticTelemetryFrame frame) {
        enqueue(JsonEncoder.object()
                .field("type", "telemetry")
                .field("monitor", frame.monitorType().name())
                .field("eventClass", frame.eventClassName())
                .field("listenerClass", frame.listenerClassName())
                .field("executorClass", frame.executorClassName())
                .field("plugin", frame.pluginName())
                .field("durationNanos", frame.durationNanos())
                .field("observedAtNanos", frame.observedAtNanos())
                .build());
    }

    public void writeDiagnostic(DiagnosticMetricSnapshot snapshot) {
        enqueue(JsonEncoder.object()
                .field("type", "diagnostic")
                .field("monitor", snapshot.key().monitorType().name())
                .field("eventClass", snapshot.key().primary())
                .field("listenerClass", snapshot.key().secondary())
                .field("executorClass", snapshot.key().tertiary())
                .field("plugin", snapshot.key().quaternary())
                .field("count", snapshot.count())
                .field("minNanos", snapshot.minNanos())
                .field("maxNanos", snapshot.maxNanos())
                .field("meanNanos", snapshot.meanNanos())
                .field("p95Nanos", snapshot.p95Nanos())
                .field("spikeCount", snapshot.spikeCount())
                .field("lastSpikeNanos", snapshot.lastSpikeNanos())
                .field("droppedFrames", snapshot.droppedFrames())
                .field("computedAtMillis", snapshot.computedAtMillis())
                .build());
    }

    public void writeSessionStart(String sessionId, long startedAtMillis, String platform, String version,
                                  String capabilities) {
        enqueue(JsonEncoder.object()
                .field("type", "session_start")
                .field("sessionId", sessionId)
                .field("startedAtMillis", startedAtMillis)
                .field("platform", platform)
                .field("version", version)
                .field("capabilities", capabilities)
                .build());
    }

    public void writeSessionEnd(String sessionId, long endedAtMillis, String reason) {
        enqueue(JsonEncoder.object()
                .field("type", "session_end")
                .field("sessionId", sessionId)
                .field("endedAtMillis", endedAtMillis)
                .field("reason", reason)
                .build());
    }

    /** Asks the writer thread to flush; never touches the file from the caller. */
    public void commit() {
        flushRequested = true;
    }

    public long writtenCount() {
        return written.get();
    }

    public long droppedCount() {
        return dropped.get();
    }

    @Override
    public void close() {
        if (!closing.compareAndSet(false, true)) {
            return;
        }
        try {
            writerThread.join(CLOSE_JOIN_MILLIS);
            if (writerThread.isAlive()) {
                // Last resort: abandon the drain. The writer thread closes the file itself when it exits.
                aborted = true;
                writerThread.interrupt();
                writerThread.join(1000L);
                for (String stranded; (stranded = queue.poll()) != null; ) {
                    dropped.incrementAndGet();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long total = dropped.get();
        if (total > 0) {
            OphanimLogger.shared().log(Level.WARNING,
                    "Log writer closed for " + logFile + ": written=" + written.get() + " dropped=" + total);
        }
    }

    void enqueue(String json) {
        if (terminated || !queue.offer(json)) {
            dropped.incrementAndGet();
            return;
        }
        // The writer may have finished its final drain between our check and the offer.
        if (terminated && queue.remove(json)) {
            dropped.incrementAndGet();
        }
    }

    private void writerLoop(BufferedWriter writer) {
        int pending = 0;
        long lastSummaryNanos = System.nanoTime();
        long reportedDrops = 0;
        try {
            while (!closing.get()) {
                String json = queue.poll(POLL_MILLIS, TimeUnit.MILLISECONDS);
                if (json != null) {
                    pending += writeRecord(writer, json);
                    if (pending >= AUTO_FLUSH_THRESHOLD) {
                        flush(writer);
                        pending = 0;
                    }
                }
                if (flushRequested) {
                    flushRequested = false;
                    flush(writer);
                    pending = 0;
                }
                long now = System.nanoTime();
                if (now - lastSummaryNanos >= SUMMARY_INTERVAL_NANOS) {
                    lastSummaryNanos = now;
                    long total = dropped.get();
                    if (total > reportedDrops) {
                        OphanimLogger.shared().log(Level.WARNING, "Log writer for " + logFile + " has dropped "
                                + (total - reportedDrops) + " records in the last minute (" + total + " total)");
                        reportedDrops = total;
                    }
                }
            }
        } catch (InterruptedException ignored) {
            aborted = true;
        } finally {
            terminated = true;
            if (!aborted) {
                for (String json; (json = queue.poll()) != null; ) {
                    writeRecord(writer, json);
                }
            }
            try {
                writer.close();
            } catch (IOException e) {
                OphanimLogger.shared().log(Level.WARNING, "Failed to close log writer for " + logFile, e);
            }
        }
    }

    private int writeRecord(BufferedWriter writer, String json) {
        try {
            writer.write(json);
            writer.write('\n');
            written.incrementAndGet();
            return 1;
        } catch (IOException e) {
            if (dropped.getAndIncrement() == 0) {
                OphanimLogger.shared().log(Level.WARNING, "Failed to write log record to " + logFile, e);
            }
            return 0;
        }
    }

    private void flush(BufferedWriter writer) {
        try {
            writer.flush();
        } catch (IOException e) {
            OphanimLogger.shared().log(Level.WARNING, "Failed to flush log writer for " + logFile, e);
        }
    }
}
