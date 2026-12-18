package me.stella.bukkit.collect;

import me.stella.common.metrics.MetricEngine;
import me.stella.common.metrics.MetricSlot;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;

/**
 * Times one listener without altering its behavior (plan 4.5.1).
 *
 * <p>Hot path: no allocation, logging, reflection, locks or volatile access on the server thread. A non-matching
 * event subtype goes straight to the delegate, untimed. With recording off the clock is not read. Exceptions from the
 * delegate propagate unchanged (same instance); recording happens in {@code finally} and its own failures are
 * swallowed and counted by the gate. The recording flag is checked again after the delegate returns, so a sample that
 * finishes after {@code flushOnStop()} is dropped.
 *
 * <p>Retention: holds the delegate and the declared event class (plugin classes), plus engine, slot and gate (no
 * plugin references). It is reachable only through the server's own {@code RegisteredListener}, so it lives and dies
 * with the server's registration.
 */
public final class OphanimTimedExecutor implements EventExecutor {

    private final EventExecutor delegate;
    private final MetricSlot slot;
    private final Class<? extends Event> declaredEvent;
    private final MetricEngine engine;
    private final RecordingGate gate;

    public OphanimTimedExecutor(EventExecutor delegate, MetricSlot slot, Class<? extends Event> declaredEvent,
                                MetricEngine engine, RecordingGate gate) {
        this.delegate = delegate;
        this.slot = slot;
        this.declaredEvent = declaredEvent;
        this.engine = engine;
        this.gate = gate;
    }

    @Override
    public void execute(Listener listener, Event event) throws EventException {
        if (!declaredEvent.isInstance(event) || !isRecording()) {
            delegate.execute(listener, event);
            return;
        }
        long t0 = System.nanoTime();
        try {
            delegate.execute(listener, event);
        } finally {
            record(System.nanoTime() - t0);
        }
    }

    private boolean isRecording() {
        RecordingGate g = gate;
        return Thread.currentThread() == g.serverThread ? g.recording : g.isRecordingVolatile();
    }

    private void record(long nanos) {
        try {
            if (isRecording()) {
                engine.record(slot, nanos);
            }
        } catch (Throwable t) {
            gate.recordFailure(t);
        }
    }

    public EventExecutor delegate() {
        return delegate;
    }

    public MetricSlot slot() {
        return slot;
    }

    public Class<? extends Event> declaredEvent() {
        return declaredEvent;
    }

    @Override
    public String toString() {
        return delegate.toString();
    }
}
