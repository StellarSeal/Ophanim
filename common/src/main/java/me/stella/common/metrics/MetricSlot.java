package me.stella.common.metrics;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Handle for one registered component. Immutable apart from the tombstone state; created only by
 * {@link MetricRegistry}. Any thread may read it.
 */
public final class MetricSlot {

    private static final int ACTIVE = 0;
    private static final int TOMBSTONED = 1;

    private final int id;
    private final ComponentId component;
    private final boolean overflow;
    private final AtomicInteger state = new AtomicInteger(ACTIVE);

    MetricSlot(int id, ComponentId component, boolean overflow) {
        this.id = id;
        this.component = Objects.requireNonNull(component, "component");
        this.overflow = overflow;
    }

    public int id() {
        return id;
    }

    public ComponentId component() {
        return component;
    }

    /** True for a per-plugin or the global overflow slot, which aggregates several components. */
    public boolean isOverflow() {
        return overflow;
    }

    public boolean isTombstoned() {
        return state.get() == TOMBSTONED;
    }

    /** Idempotent; returns true only for the call that performed the transition. */
    boolean tombstone() {
        return state.compareAndSet(ACTIVE, TOMBSTONED);
    }

    @Override
    public String toString() {
        return "MetricSlot[" + id + (overflow ? ", overflow" : "") + (isTombstoned() ? ", tombstoned" : "") + ", " + component + "]";
    }
}
