package me.stella.common.metrics;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Handle for one registered component. Created only by {@link MetricRegistry}; any thread may hold it. Its identity
 * fields are final, and so are its accumulation arrays: releasing a slot from the registry never touches them, so a
 * late writer holding the handle writes harmlessly into memory that is collected with the handle.
 */
public final class MetricSlot {

    private static final int ACTIVE = 0;
    private static final int TOMBSTONED = 1;
    private static final VarHandle STRIPED;

    static {
        try {
            STRIPED = MethodHandles.lookup().findVarHandle(MetricSlot.class, "striped", StripedStats.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final int id;
    private final ComponentId component;
    private final boolean overflow;
    private final AtomicInteger state = new AtomicInteger(ACTIVE);

    /** Server-thread double buffer; indexed by the engine's active index. */
    final MainEpoch[] main = {new MainEpoch(), new MainEpoch()};

    /** Off-thread accumulators; null until declared async-capable or first used off the server thread. */
    private volatile StripedStats striped;

    // server thread only
    long lastTickId;
    int lastEntry;

    // reader thread only: window sequence during which the tombstone was first observed (0 = not yet)
    long tombstoneSeenSeq;

    MetricSlot(int id, ComponentId component, boolean overflow, boolean asyncCapable) {
        this.id = id;
        this.component = Objects.requireNonNull(component, "component");
        this.overflow = overflow;
        if (asyncCapable) {
            this.striped = new StripedStats();
        }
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

    /** True once the off-thread accumulators exist. */
    public boolean hasStripedPath() {
        return striped != null;
    }

    StripedStats striped() {
        return striped;
    }

    /** At most one winner publishes; losers discard their copy and use the winner's. Off the server thread only. */
    StripedStats stripedOrCreate() {
        StripedStats s = striped;
        if (s != null) {
            return s;
        }
        StripedStats fresh = new StripedStats();
        StripedStats witness = (StripedStats) STRIPED.compareAndExchange(this, null, fresh);
        return witness == null ? fresh : witness;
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
