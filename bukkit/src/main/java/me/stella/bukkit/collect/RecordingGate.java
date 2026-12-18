package me.stella.bukkit.collect;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared on/off switch and failure counter for every {@link OphanimTimedExecutor}.
 *
 * <p>Two copies of the flag exist. {@code recording} is a plain field written and read only by the server thread, so
 * the hot path pays no volatile access there; it is also what stops samples that finish after
 * {@code MetricEngine.flushOnStop()}. Other threads read {@code recordingTwin}, which the server thread volatile-writes
 * together with the plain field in {@link #setRecording}.
 *
 * <p>Failure isolation: {@link #recordFailure} counts failures of {@code engine.record}. After {@code maxFailures} the
 * gate trips: it turns the volatile twin off, turns the plain flag off when called on the server thread, and runs
 * {@code onTrip} once on the failing thread. When the failing thread is not the server thread the plain flag stays on
 * until the server thread runs {@link #setRecording}; {@code onTrip} is expected to schedule that and the restore
 * (WP-2A2). Holds no plugin references.
 */
public final class RecordingGate {

    public static final int DEFAULT_MAX_FAILURES = 10;

    final Thread serverThread;
    private final int maxFailures;
    private final Runnable onTrip;

    // server thread only
    boolean recording;
    private volatile boolean recordingTwin;

    private final AtomicInteger failures = new AtomicInteger();
    private volatile boolean tripped;
    private volatile String firstFailure = "";

    public RecordingGate(Thread serverThread, int maxFailures, Runnable onTrip) {
        this.serverThread = Objects.requireNonNull(serverThread, "serverThread");
        if (maxFailures < 1) {
            throw new IllegalArgumentException("maxFailures must be >= 1");
        }
        this.maxFailures = maxFailures;
        this.onTrip = Objects.requireNonNull(onTrip, "onTrip");
    }

    public RecordingGate(Thread serverThread) {
        this(serverThread, DEFAULT_MAX_FAILURES, () -> { });
    }

    /** Server thread only. A tripped gate cannot be turned back on. */
    public void setRecording(boolean on) {
        boolean value = on && !tripped;
        recording = value;
        recordingTwin = value;
    }

    /** Server thread only, plain read. */
    public boolean isRecordingOnServerThread() {
        return recording;
    }

    /** Any thread. */
    public boolean isRecordingVolatile() {
        return recordingTwin;
    }

    public boolean isTripped() {
        return tripped;
    }

    public int failureCount() {
        return failures.get();
    }

    /** Class name and message of the first failure (a String, so no classloader is retained); empty if none. */
    public String firstFailure() {
        return firstFailure;
    }

    /** Cold path, any thread. Never throws. */
    void recordFailure(Throwable t) {
        int n = failures.incrementAndGet();
        if (n == 1) {
            try {
                firstFailure = t.getClass().getName() + ": " + t.getMessage();
            } catch (Throwable ignored) {
                firstFailure = "unprintable failure";
            }
        }
        if (n >= maxFailures && !tripped) {
            tripped = true;
            recordingTwin = false;
            if (Thread.currentThread() == serverThread) {
                recording = false;
            }
            try {
                onTrip.run();
            } catch (Throwable ignored) {
                // a failing callback must not reach the plugin either
            }
        }
    }
}
