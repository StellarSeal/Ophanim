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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Asynchronous JSON Lines log writer.
 * 
 * <p>Writes newline-delimited JSON records to a file. Each record is a single-line JSON object.
 * Buffered writes with periodic flush and explicit commit on shutdown.
 * 
 * <p>All file I/O happens off the main thread on a dedicated virtual thread consumer.
 */
public final class JsonLinesLogWriter implements AutoCloseable {
    
    private static final int QUEUE_CAPACITY = 16384;
    private static final int AUTO_FLUSH_THRESHOLD = 100;
    
    private final Path logFile;
    private final BlockingQueue<String> queue;
    private final AtomicBoolean closed;
    private final Thread writerThread;
    private volatile BufferedWriter writer;
    private volatile int pendingRecords;
    
    public JsonLinesLogWriter(Path logFile) throws IOException {
        this.logFile = logFile;
        this.queue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
        this.closed = new AtomicBoolean(false);
        this.pendingRecords = 0;
        
        // Ensure parent directory exists
        Files.createDirectories(logFile.getParent());
        
        // Open file for append
        this.writer = Files.newBufferedWriter(
                logFile,
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND
        );
        
        // Start consumer thread
        this.writerThread = Thread.ofVirtual()
                .name("ophanim-jsonl-writer-" + logFile.getFileName())
                .start(this::writerLoop);
    }
    
    /**
     * Write a telemetry frame as JSON Lines record.
     */
    public void writeTelemetry(SemanticTelemetryFrame frame) {
        if (closed.get()) {
            return;
        }
        
        String json = String.format(
                "{\"type\":\"telemetry\",\"monitor\":\"%s\",\"eventClass\":\"%s\",\"listenerClass\":\"%s\",\"executorClass\":\"%s\",\"plugin\":\"%s\",\"durationNanos\":%d,\"observedAtNanos\":%d}",
                escapeJson(frame.monitorType().name()),
                escapeJson(frame.eventClassName()),
                escapeJson(frame.listenerClassName()),
                escapeJson(frame.executorClassName()),
                escapeJson(frame.pluginName()),
                frame.durationNanos(),
                frame.observedAtNanos()
        );
        
        enqueue(json);
    }
    
    /**
     * Write a diagnostic snapshot as JSON Lines record.
     */
    public void writeDiagnostic(DiagnosticMetricSnapshot snapshot) {
        if (closed.get()) {
            return;
        }
        
        String json = String.format(
                "{\"type\":\"diagnostic\",\"monitor\":\"%s\",\"eventClass\":\"%s\",\"listenerClass\":\"%s\",\"executorClass\":\"%s\",\"plugin\":\"%s\",\"count\":%d,\"minNanos\":%d,\"maxNanos\":%d,\"meanNanos\":%.2f,\"p95Nanos\":%d,\"spikeCount\":%d,\"lastSpikeNanos\":%d,\"droppedFrames\":%d,\"computedAtMillis\":%d}",
                escapeJson(snapshot.key().monitorType().name()),
                escapeJson(snapshot.key().primary()),
                escapeJson(snapshot.key().secondary()),
                escapeJson(snapshot.key().tertiary()),
                escapeJson(snapshot.key().quaternary()),
                snapshot.count(),
                snapshot.minNanos(),
                snapshot.maxNanos(),
                snapshot.meanNanos(),
                snapshot.p95Nanos(),
                snapshot.spikeCount(),
                snapshot.lastSpikeNanos(),
                snapshot.droppedFrames(),
                snapshot.computedAtMillis()
        );
        
        enqueue(json);
    }
    
    /**
     * Write session start metadata.
     */
    public void writeSessionStart(String sessionId, long startedAtMillis, String platform, String version) {
        if (closed.get()) {
            return;
        }
        
        String json = String.format(
                "{\"type\":\"session_start\",\"sessionId\":\"%s\",\"startedAtMillis\":%d,\"platform\":\"%s\",\"version\":\"%s\"}",
                escapeJson(sessionId),
                startedAtMillis,
                escapeJson(platform),
                escapeJson(version)
        );
        
        enqueue(json);
    }
    
    /**
     * Write session end metadata.
     */
    public void writeSessionEnd(String sessionId, long endedAtMillis, String reason) {
        if (closed.get()) {
            return;
        }
        
        String json = String.format(
                "{\"type\":\"session_end\",\"sessionId\":\"%s\",\"endedAtMillis\":%d,\"reason\":\"%s\"}",
                escapeJson(sessionId),
                endedAtMillis,
                escapeJson(reason)
        );
        
        enqueue(json);
    }
    
    /**
     * Force flush pending records to disk.
     */
    public void commit() {
        if (closed.get()) {
            return;
        }
        
        try {
            if (writer != null) {
                writer.flush();
            }
        } catch (IOException e) {
            OphanimLogger.shared().log(Level.WARNING, "Failed to flush log writer for " + logFile, e);
        }
    }
    
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        
        // Signal writer thread to stop
        writerThread.interrupt();
        
        // Wait for writer thread with timeout
        try {
            writerThread.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        
        // Close writer
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException e) {
                OphanimLogger.shared().log(Level.WARNING, "Failed to close log writer for " + logFile, e);
            }
        }
    }
    
    private void enqueue(String json) {
        if (!queue.offer(json)) {
            // Queue full, drop record
            OphanimLogger.shared().log(Level.WARNING, "Log queue full, dropping record for " + logFile);
        }
    }
    
    private void writerLoop() {
        while (!closed.get() || !queue.isEmpty()) {
            try {
                String json = queue.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (json != null) {
                    writer.write(json);
                    writer.newLine();
                    pendingRecords++;
                    
                    // Auto-flush after threshold
                    if (pendingRecords >= AUTO_FLUSH_THRESHOLD) {
                        writer.flush();
                        pendingRecords = 0;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (IOException e) {
                OphanimLogger.shared().log(Level.SEVERE, "Failed to write log record to " + logFile, e);
            }
        }
        
        // Final flush
        try {
            if (writer != null) {
                writer.flush();
            }
        } catch (IOException e) {
            OphanimLogger.shared().log(Level.WARNING, "Failed to flush writer during shutdown for " + logFile, e);
        }
    }
    
    private static String escapeJson(String value) {
        if (value == null) {
            return "null";
        }
        return value
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}
