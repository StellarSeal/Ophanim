package me.stella.common.metrics;

import me.stella.common.bootstrap.OphanimRuntime;
import me.stella.common.logging.session.SessionLogManager;
import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.ResilientScheduler;
import me.stella.common.utility.MutableReference;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Runtime service that owns the {@link MetricRegistry}, the {@link MetricEngine}, the {@link MetricReader} and the
 * heartbeat. Start it after the session log service; the runtime stops services in reverse order, so the final report
 * is written before the session log closes.
 *
 * <p>The thread that calls {@link #start} is the server thread (plugin enable runs on it on Paper). On platforms
 * without one (Velocity, Bungee) a thread that never records is given to the engine, so every sample takes the striped
 * path, and no heartbeat runs.
 *
 * <p>{@link #stop} order: (1) disable the heartbeat, then {@code flushOnStop()} on the server thread (directly when the
 * caller is that thread, otherwise through the dispatcher with a 5 s wait); (2) cancel the periodic reader; (3)
 * {@link MetricReader#finish()}, which waits for an in-flight run, drains striped deltas and both epochs and writes
 * the final report.
 */
public final class MetricsService implements OphanimRuntime.Service {

    public static final MutableReference<MetricsService> SELF = MutableReference.empty();

    public static final long DEFAULT_DRAIN_MILLIS = 250L;
    public static final long DEFAULT_REPORT_MILLIS = 60_000L;
    public static final long DEFAULT_HEARTBEAT_MILLIS = 50L;
    private static final long FLUSH_WAIT_SECONDS = 5L;

    private final long drainMillis;
    private final long reportMillis;
    private final long heartbeatMillis;
    private final int ticksPerWindow;
    private final int topN;

    private volatile MetricRegistry registry;
    private volatile MetricEngine engine;
    private volatile MetricReader reader;
    private HeartbeatTask heartbeat;
    private ResilientScheduler.TaskHandle<?> heartbeatHandle;
    private ResilientScheduler.TaskHandle<?> readerHandle;
    private OphanimRuntime runtime;
    private Thread serverThread; // null when the platform has none
    private volatile long lastReportNanos;
    private volatile long failures;

    public MetricsService() {
        this(DEFAULT_DRAIN_MILLIS, DEFAULT_REPORT_MILLIS, DEFAULT_HEARTBEAT_MILLIS,
                MetricEngine.DEFAULT_TICKS_PER_WINDOW, MetricReader.DEFAULT_TOP_N);
    }

    public MetricsService(long drainMillis, long reportMillis, long heartbeatMillis, int ticksPerWindow, int topN) {
        if (drainMillis < 1L || reportMillis < 1L || heartbeatMillis < 1L) {
            throw new IllegalArgumentException("intervals must be >= 1 ms");
        }
        this.drainMillis = drainMillis;
        this.reportMillis = reportMillis;
        this.heartbeatMillis = heartbeatMillis;
        this.ticksPerWindow = ticksPerWindow;
        this.topN = topN;
    }

    public MetricRegistry registry() {
        return registry;
    }

    public MetricEngine engine() {
        return engine;
    }

    public MetricReader reader() {
        return reader;
    }

    /** True if a server thread was captured (false on Velocity and Bungee). */
    public boolean hasServerThread() {
        return serverThread != null;
    }

    @Override
    public void start(OphanimRuntime runtime) {
        this.runtime = runtime;
        ServerPlatform platform = runtime.platform().platform();
        boolean hasServer = platform != ServerPlatform.VELOCITY && platform != ServerPlatform.BUNGEE;
        serverThread = hasServer ? Thread.currentThread() : null;
        // Never matches a running thread, so every record on a platform without a server thread is striped.
        Thread engineThread = hasServer ? serverThread : new Thread((Runnable) () -> { }, "ophanim-no-server-thread");

        SessionLogManager sessionLog = SessionLogManager.SELF.get();
        Consumer<String> sink = sessionLog == null ? json -> { } : sessionLog::logDiagnosticLine;
        MetricRegistry newRegistry = new MetricRegistry();
        MetricEngine newEngine = new MetricEngine(newRegistry, ticksPerWindow, engineThread);
        MetricReader newReader = new MetricReader(newEngine, sink, topN);
        registry = newRegistry;
        engine = newEngine;
        reader = newReader;

        ResilientScheduler scheduler = runtime.scheduler();
        long reportNanos = TimeUnit.MILLISECONDS.toNanos(reportMillis);
        lastReportNanos = System.nanoTime();
        Duration drain = Duration.ofMillis(drainMillis);
        readerHandle = scheduler.scheduleVirtualAtFixedRate(drain, drain, () -> {
            try {
                long now = System.nanoTime();
                boolean due = now - lastReportNanos >= reportNanos;
                if (newReader.poll(due) && due) {
                    lastReportNanos = now;
                }
            } catch (Throwable t) {
                if (failures++ % 240L == 0L) {
                    runtime.logger().log(Level.WARNING, "Metric reader failed (run " + failures + ")", t);
                }
            }
        });
        if (hasServer) {
            heartbeat = new HeartbeatTask(newEngine, runtime.dispatcher(), () -> false);
            Duration beat = Duration.ofMillis(heartbeatMillis);
            heartbeatHandle = scheduler.scheduleVirtualAtFixedRate(beat, beat, heartbeat);
        }
        SELF.set(this);
    }

    @Override
    public void stop() {
        if (SELF.get() == this) {
            SELF.clear();
        }
        MetricEngine stopping = engine;
        MetricReader finishing = reader;
        if (stopping == null || finishing == null) {
            return;
        }
        if (heartbeat != null) {
            heartbeat.stop();
            heartbeatHandle.cancel();
        }
        flushOnServerThread(stopping);
        if (readerHandle != null) {
            readerHandle.cancel();
        }
        finishing.finish();
        runtime = null; // the engine, reader and registry stay readable for tests and are dropped with the service
    }

    private void flushOnServerThread(MetricEngine stopping) {
        if (serverThread == null || Thread.currentThread() == serverThread) {
            stopping.flushOnStop();
            return;
        }
        try {
            CompletableFuture<Void> done = runtime.dispatcher().runTaskSync(stopping::flushOnStop);
            if (done != null) {
                done.get(FLUSH_WAIT_SECONDS, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            runtime.logger().warning("Interrupted while flushing metrics; the final report may be incomplete");
        } catch (Exception e) {
            runtime.logger().log(Level.WARNING, "Could not flush metrics on the server thread; the final report may be incomplete", e);
        }
    }
}
