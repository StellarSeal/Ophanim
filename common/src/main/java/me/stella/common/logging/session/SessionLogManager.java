package me.stella.common.logging.session;

import me.stella.common.diagnostics.DiagnosticMetricSnapshot;
import me.stella.common.logging.OphanimLogger;
import me.stella.common.monitors.SemanticTelemetryFrame;
import me.stella.common.scheduler.ResilientScheduler;
import me.stella.common.utility.MutableReference;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.regex.Pattern;

/**
 * Session-based diagnostic and telemetry log manager.
 *
 * <p>Creates one directory per session and manages JSON Lines writers for metadata, telemetry and
 * diagnostics. Layout:
 * <pre>
 * &lt;dataDirectory&gt;/sessions/&lt;session-id&gt;/
 *   metadata.jsonl
 *   telemetry.jsonl
 *   diagnostics.jsonl
 * </pre>
 * On creation, old sessions are pruned: only the newest {@value #MAX_SESSIONS} are kept and the oldest
 * are removed while the total exceeds 512 MiB.
 */
public final class SessionLogManager implements AutoCloseable {

    public static final MutableReference<SessionLogManager> SELF = MutableReference.empty();

    static final int MAX_SESSIONS = 20;
    static final long MAX_TOTAL_BYTES = 512L * 1024 * 1024;
    private static final Pattern SESSION_ID = Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}-\\d{2}-\\d{2}Z_[0-9a-f]{6}");
    private static final long DEFAULT_AUTO_COMMIT_INTERVAL_MS = 5000L;

    private final LogSession session;
    private final Path sessionDirectory;
    private final JsonLinesLogWriter metadataWriter;
    private final JsonLinesLogWriter telemetryWriter;
    private final JsonLinesLogWriter diagnosticsWriter;
    private final AtomicBoolean closed;
    private volatile ResilientScheduler.TaskHandle<?> autoCommitTask;

    public SessionLogManager(Path dataDirectory, String platform, String version, String capabilities) throws IOException {
        this(dataDirectory, platform, version, capabilities, MAX_SESSIONS, MAX_TOTAL_BYTES);
    }

    SessionLogManager(Path dataDirectory, String platform, String version, String capabilities,
                      int maxSessions, long maxBytes) throws IOException {
        this.session = LogSession.create();
        this.closed = new AtomicBoolean(false);

        Path sessionsRoot = dataDirectory.resolve("sessions");
        this.sessionDirectory = sessionsRoot.resolve(session.sessionId());
        Files.createDirectories(sessionDirectory);

        JsonLinesLogWriter metadata = null;
        JsonLinesLogWriter telemetry = null;
        JsonLinesLogWriter diagnostics = null;
        try {
            metadata = new JsonLinesLogWriter(sessionDirectory.resolve("metadata.jsonl"));
            telemetry = new JsonLinesLogWriter(sessionDirectory.resolve("telemetry.jsonl"));
            diagnostics = new JsonLinesLogWriter(sessionDirectory.resolve("diagnostics.jsonl"));
        } catch (IOException | RuntimeException e) {
            closeQuietly(metadata);
            closeQuietly(telemetry);
            closeQuietly(diagnostics);
            throw e;
        }
        this.metadataWriter = metadata;
        this.telemetryWriter = telemetry;
        this.diagnosticsWriter = diagnostics;

        metadataWriter.writeSessionStart(
                session.sessionId(),
                session.startedAtMillis(),
                platform != null ? platform : "unknown",
                version != null ? version : "unknown",
                capabilities != null ? capabilities : "unknown"
        );
        metadataWriter.commit();

        prune(sessionsRoot, session.sessionId(), maxSessions, maxBytes);

        OphanimLogger.shared().log(Level.INFO, "Session log manager started: " + sessionDirectory);
    }

    private static void closeQuietly(JsonLinesLogWriter writer) {
        if (writer != null) {
            writer.close();
        }
    }

    /**
     * Removes the oldest session directories until at most {@code maxSessions} remain and the total size is
     * within {@code maxBytes}. Only direct children whose names match the session id format are considered,
     * symlinks are never followed, and {@code currentSessionId} is never deleted.
     */
    static void prune(Path sessionsRoot, String currentSessionId, int maxSessions, long maxBytes) {
        List<Path> sessions = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(sessionsRoot)) {
            for (Path child : stream) {
                String name = child.getFileName().toString();
                if (SESSION_ID.matcher(name).matches()
                        && Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                    sessions.add(child);
                }
            }
        } catch (IOException e) {
            OphanimLogger.shared().log(Level.WARNING, "Failed to scan session logs in " + sessionsRoot, e);
            return;
        }
        sessions.sort(Comparator.comparing(path -> path.getFileName().toString()));

        long[] sizes = new long[sessions.size()];
        long total = 0;
        for (int i = 0; i < sizes.length; i++) {
            sizes[i] = sizeOf(sessions.get(i));
            total += sizes[i];
        }
        int remaining = sessions.size();
        for (int i = 0; i < sizes.length && (remaining > maxSessions || total > maxBytes); i++) {
            Path oldest = sessions.get(i);
            if (oldest.getFileName().toString().equals(currentSessionId)) {
                continue;
            }
            if (deleteTree(oldest)) {
                remaining--;
                total -= sizes[i];
            }
        }
    }

    private static long sizeOf(Path directory) {
        long[] size = {0};
        try {
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile()) {
                        size[0] += attrs.size();
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
        return size[0];
    }

    private static boolean deleteTree(Path directory) {
        try {
            // walkFileTree does not follow symlinks by default; a link is deleted, never its target.
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
            return true;
        } catch (IOException e) {
            OphanimLogger.shared().log(Level.WARNING, "Failed to prune old session " + directory, e);
            return false;
        }
    }

    /**
     * Start auto-commit task.
     */
    public void startAutoCommit(ResilientScheduler scheduler) {
        if (closed.get()) {
            return;
        }
        if (scheduler == null) {
            OphanimLogger.shared().log(Level.WARNING, "Scheduler unavailable, auto-commit disabled");
            return;
        }

        Duration interval = Duration.ofMillis(DEFAULT_AUTO_COMMIT_INTERVAL_MS);
        autoCommitTask = scheduler.scheduleVirtualAtFixedRate(interval, interval, this::commit);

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
