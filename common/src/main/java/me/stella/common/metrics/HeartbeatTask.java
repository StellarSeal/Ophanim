package me.stella.common.metrics;

import me.stella.common.scheduler.TaskDispatcher;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Drives {@link MetricEngine#onHeartbeat()} on the server thread when no tick source is active (pause-when-empty,
 * Spigot, 1.12). Meant to be scheduled periodically by a non-server thread; each run does nothing if a tick source is
 * active, and otherwise submits at most one sync task: while the previous one has not completed, runs are no-ops.
 */
public final class HeartbeatTask implements Runnable {

    private final MetricEngine engine;
    private final TaskDispatcher dispatcher;
    private final BooleanSupplier tickSourceActive;
    private final AtomicBoolean outstanding = new AtomicBoolean();
    private volatile boolean stopped;

    public HeartbeatTask(MetricEngine engine, TaskDispatcher dispatcher, BooleanSupplier tickSourceActive) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        this.tickSourceActive = Objects.requireNonNull(tickSourceActive, "tickSourceActive");
    }

    @Override
    public void run() {
        if (stopped || tickSourceActive.getAsBoolean() || !outstanding.compareAndSet(false, true)) {
            return;
        }
        try {
            CompletableFuture<Void> status = dispatcher.runTaskSync(this::beat);
            if (status == null) {
                outstanding.set(false);
            } else {
                // completes normally, exceptionally or cancelled; all of them free the slot
                status.whenComplete((v, e) -> outstanding.set(false));
            }
        } catch (Throwable t) {
            outstanding.set(false);
            throw t;
        }
    }

    private void beat() {
        // A task queued before stop() may run after the engine's final flush; it must not touch the engine then.
        if (!stopped) {
            engine.onHeartbeat();
        }
    }

    /**
     * Permanently disables the task. Call it before submitting the engine's {@code flushOnStop} to the server thread:
     * any heartbeat that runs after the flush then sees the flag and does nothing.
     */
    public void stop() {
        stopped = true;
    }

    /** True while a submitted sync task has not completed. */
    public boolean isOutstanding() {
        return outstanding.get();
    }
}
