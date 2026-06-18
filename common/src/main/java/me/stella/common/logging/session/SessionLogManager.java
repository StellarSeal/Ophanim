package me.stella.common.logging.session;

import me.stella.common.diagnostics.DiagnosticMetricSnapshot;
import me.stella.common.logging.OphanimLogger;
import me.stella.common.monitors.SemanticTelemetryFrame;
import me.stella.common.scheduler.ExecutionThreadType;
import me.stella.common.scheduler.ResilientScheduler;
import me.stella.common.scheduler.TaskDispatcher;
import me.stella.common.scheduler.TaskHandle;
import me.stella.common.utility.MutableReference;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

/**
 * Session-based diagnostic and telemetry log manager.
 * 
 * <p>Creates structured log directories per session and manages JSON Lines writers
 * for telemetry and diagnostic data. Supports auto-commit and shutdown hooks.
 * 
 * <p>Directory layout:
 * <pre>
 * ophanim-logs/
 *   sessions/
 *     &lt;session-id&gt;/
 *       telemetry.jsonl
 *       diagnostics.jsonl
 *       metadata.jsonl
 * </pre>
 */
public final class SessionLogManager implements AutoCloseable {
    
    public static final MutableReference<SessionLogManager> SELF = MutableReference.empty();
    
    private static final Path DEFAULT_LOG_BASE = Paths.get("ophanim-logs");
    private static final long DEFAULT_AUTO_COMMIT_INTERVAL_MS = 5000L;
    
    private final LogSession session;
    private final Path sessionDirectory;
    private final JsonLinesLogWriter metadataWriter;
    private final JsonLinesLogWriter telemetryWriter;
    private final JsonLinesLogWriter diagnosticsWriter;
    private final AtomicBoolean closed;
    private volatile TaskHandle<?> autoCommitTask;
    
    public SessionLogManager(Path logBase, String platform, String version) throws IOException {
        this.session = LogSession.create();
        this.closed = new AtomicBoolean(false);
        
        // Create session directory
        this.sessionDirectory = logBase
                .resolve("sessions")
                .resolve(session.sessionId());
        
        Files.createDirectories(sessionDirectory);
        
        // Create writers
        this.metadataWriter = new JsonLinesLogWriter(sessionDirectory.resolve("metadata.jsonl"));
        this.telemetryWriter = new JsonLinesLogWriter(sessionDirectory.resolve("telemetry.jsonl"));
        this.diagnosticsWriter = new JsonLinesLogWriter(sessionDirectory.resolve("diagnostics.jsonl"));
        
        // Write session start
        metadataWriter.writeSessionStart(
                session.sessionId(),
                session.startedAtMillis(),
                platform != null ? platform : "unknown",
                version != null ? version : "unknown"
        );
        metadataWriter.commit();
        
        OphanimLogger.shared().log(Level.INFO, "Session log manager started: " + session.sessionId());
    }
    
    public static SessionLogManager create(String platform, String version) throws IOException {
        return new SessionLogManager(DEFAULT_LOG_BASE, platform, version);
    }
    
    /**
     * Start auto-commit task.
     */
    public void startAutoCommit() {
        if (closed.get()) {
            return;
        }
        
        TaskDispatcher dispatcher = TaskDispatcher.SELF.get();
        if (dispatcher == null) {
            OphanimLogger.shared().log(Level.WARNING, "TaskDispatcher unavailable, auto-commit disabled");
            return;
        }
        
        ResilientScheduler scheduler = new ResilientScheduler(dispatcher);
        autoCommitTask = scheduler.scheduleAtFixedRate(
                ExecutionThreadType.VIRTUAL,
                this::commit,
                DEFAULT_AUTO_COMMIT_INTERVAL_MS,
                DEFAULT_AUTO_COMMIT_INTERVAL_MS
        );
        
        OphanimLogger.shared().log(Level.INFO, "Auto-commit enabled with " 
                + DEFAULT_AUTO_COMMIT_INTERVAL_MS + "ms interval");
    }
    
    /**
     * Log a telemetry frame.
     */
    public void logTelemetry(SemanticTelemetryFrame frame) {
        if (closed.get()) {
            return;
        }
        telemetryWriter.writeTelemetry(frame);
    }
    
    /**
     * Log a diagnostic snapshot.
     */
    public void logDiagnostic(DiagnosticMetricSnapshot snapshot) {
        if (closed.get()) {
            return;
        }
        diagnosticsWriter.writeDiagnostic(snapshot);
    }
    
    /**
     * Log multiple diagnostic snapshots.
     */
    public void logDiagnostics(Map<?, DiagnosticMetricSnapshot> snapshots) {
        if (closed.get()) {
            return;
        }
        for (DiagnosticMetricSnapshot snapshot : snapshots.values()) {
            diagnosticsWriter.writeDiagnostic(snapshot);
        }
    }
    
    /**
     * Commit all pending writes to disk.
     */
    public void commit() {
        if (closed.get()) {
            return;
        }
        
        metadataWriter.commit();
        telemetryWriter.commit();
        diagnosticsWriter.commit();
    }
    
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        
        // Cancel auto-commit
        if (autoCommitTask != null) {
            autoCommitTask.cancel();
            autoCommitTask = null;
        }
        
        // Write session end
        try {
            metadataWriter.writeSessionEnd(
                    session.sessionId(),
                    System.currentTimeMillis(),
                    "shutdown"
            );
            metadataWriter.commit();
        } catch (Exception e) {
            OphanimLogger.shared().log(Level.WARNING, "Failed to write session end", e);
        }
        
        // Close all writers
        try {
            metadataWriter.close();
            telemetryWriter.close();
            diagnosticsWriter.close();
        } catch (Exception e) {
            OphanimLogger.shared().log(Level.WARNING, "Failed to close log writers", e);
        }
        
        OphanimLogger.shared().log(Level.INFO, "Session log manager closed: " + session.sessionId());
    }
    
    public LogSession session() {
        return session;
    }
    
    public Path sessionDirectory() {
        return sessionDirectory;
    }
}
