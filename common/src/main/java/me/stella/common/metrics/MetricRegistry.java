package me.stella.common.metrics;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Maps {@link ComponentId}s to dense {@link MetricSlot}s.
 *
 * <p>Threading: {@link #register}, {@link #tombstonePlugin} may be called from any thread, but only during setup,
 * never from a hot path (mutations take a short lock that never wraps blocking work). {@link #get}, {@link #size},
 * {@link #overflowRegistrations} and {@link #lookup} are lock-free and callable from any thread, including the reader.
 *
 * <p>Semantics:
 * <ul>
 *   <li>Ids are dense, assigned in creation order and never reused. Id 0 is the global overflow slot.</li>
 *   <li>{@code register} is idempotent while the slot is active. After the slot is tombstoned, registering the same
 *       component creates a new slot with a new id; the old slot stays readable by id.</li>
 *   <li>The cap counts live (non-tombstoned) non-overflow slots, so tombstoning frees capacity.</li>
 *   <li>Past the cap, the component gets its plugin's shared overflow slot (created on demand, not subject to the cap).
 *       Live per-plugin overflow slots are bounded by {@code maxOverflowSlots}; beyond that, and for components
 *       without a plugin, the single global overflow slot is returned. Every register call answered with an overflow
 *       slot increments {@link #overflowRegistrations}, so repeated calls for one id count repeatedly.</li>
 *   <li>{@code tombstonePlugin("")} is a no-op. {@code tombstonePlugin} also tombstones that plugin's overflow slot.</li>
 *   <li>A reader may observe a slot as active just before a concurrent tombstone; callers tolerate this.</li>
 * </ul>
 */
public final class MetricRegistry {

    public static final int DEFAULT_CAP = 4096;
    public static final int DEFAULT_MAX_OVERFLOW_SLOTS = 256;
    public static final String OVERFLOW_CLASS = "<overflow>";

    private final int cap;
    private final int maxOverflowSlots;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<ComponentId, MetricSlot> live = new ConcurrentHashMap<>();
    private final Map<String, MetricSlot> pluginOverflow = new ConcurrentHashMap<>();
    private final LongAdder overflowCount = new LongAdder();
    private final MetricSlot globalOverflow;

    // Guarded by lock for writes; the table reference and its elements are safely readable lock-free.
    private volatile AtomicReferenceArray<MetricSlot> table = new AtomicReferenceArray<>(64);
    private volatile int size;
    private int liveNormal;

    public MetricRegistry() {
        this(DEFAULT_CAP);
    }

    public MetricRegistry(int cap) {
        this(cap, DEFAULT_MAX_OVERFLOW_SLOTS);
    }

    public MetricRegistry(int cap, int maxOverflowSlots) {
        if (cap < 0 || maxOverflowSlots < 0) {
            throw new IllegalArgumentException("cap and maxOverflowSlots must be >= 0");
        }
        this.cap = cap;
        this.maxOverflowSlots = maxOverflowSlots;
        this.globalOverflow = new MetricSlot(0, new ComponentId.TaskId("", OVERFLOW_CLASS, false), true, false);
        table.set(0, globalOverflow);
        size = 1;
    }

    public MetricSlot register(ComponentId id) {
        return register(id, false);
    }

    /**
     * As {@link #register(ComponentId)}. {@code asyncCapable} allocates the off-thread accumulators now, so the first
     * off-thread record allocates nothing; otherwise they are created lazily by one CAS. Asking for it on an existing
     * slot allocates them for that slot.
     */
    public MetricSlot register(ComponentId id, boolean asyncCapable) {
        Objects.requireNonNull(id, "id");
        MetricSlot existing = live.get(id);
        if (existing != null && !existing.isTombstoned()) {
            if (asyncCapable) {
                existing.stripedOrCreate();
            }
            return existing;
        }
        lock.lock();
        try {
            existing = live.get(id);
            if (existing != null && !existing.isTombstoned()) {
                if (asyncCapable) {
                    existing.stripedOrCreate();
                }
                return existing;
            }
            if (liveNormal < cap) {
                MetricSlot slot = append(id, false, asyncCapable);
                live.put(id, slot);
                liveNormal++;
                return slot;
            }
            overflowCount.increment();
            return overflowFor(id.plugin());
        } finally {
            lock.unlock();
        }
    }

    /** Tombstones every live slot of the plugin, including its overflow slot. Returns how many changed state. */
    public int tombstonePlugin(String plugin) {
        Objects.requireNonNull(plugin, "plugin");
        if (plugin.isEmpty()) {
            return 0; // plugin-less components are never tombstoned
        }
        lock.lock();
        try {
            int changed = 0;
            List<ComponentId> dead = new ArrayList<>();
            for (Map.Entry<ComponentId, MetricSlot> e : live.entrySet()) {
                if (e.getKey().plugin().equals(plugin) && e.getValue().tombstone()) {
                    dead.add(e.getKey());
                    changed++;
                }
            }
            for (ComponentId id : dead) {
                live.remove(id);
            }
            liveNormal -= dead.size();
            MetricSlot overflow = pluginOverflow.remove(plugin);
            if (overflow != null && overflow.tombstone()) {
                changed++;
            }
            return changed;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Drops the table entry of a tombstoned slot so {@link #get} returns null and the slot becomes collectable once
     * its holders let go. The slot's own arrays are untouched. Returns false if the entry was already gone; throws for
     * a slot that is not tombstoned. The id is never reused.
     */
    public boolean release(MetricSlot slot) {
        Objects.requireNonNull(slot, "slot");
        if (!slot.isTombstoned()) {
            throw new IllegalStateException("only tombstoned slots can be released: " + slot);
        }
        lock.lock();
        try {
            AtomicReferenceArray<MetricSlot> t = table;
            int id = slot.id();
            return id < size && t.compareAndSet(id, slot, null);
        } finally {
            lock.unlock();
        }
    }

    /** Lock-free lookup by dense id; null if the id was never assigned or the slot was released. */
    public MetricSlot get(int id) {
        if (id < 0 || id >= size) {
            return null;
        }
        return table.get(id);
    }

    /** Lock-free lookup of the active slot for a component; null if absent or tombstoned. */
    public MetricSlot lookup(ComponentId id) {
        MetricSlot slot = live.get(id);
        return slot == null || slot.isTombstoned() ? null : slot;
    }

    /** Number of ids ever assigned (valid ids are 0 until size). */
    public int size() {
        return size;
    }

    public int cap() {
        return cap;
    }

    public long overflowRegistrations() {
        return overflowCount.sum();
    }

    public MetricSlot globalOverflowSlot() {
        return globalOverflow;
    }

    private MetricSlot overflowFor(String plugin) {
        if (plugin.isEmpty()) {
            return globalOverflow;
        }
        MetricSlot slot = pluginOverflow.get(plugin);
        if (slot != null) {
            return slot;
        }
        if (pluginOverflow.size() >= maxOverflowSlots) {
            return globalOverflow;
        }
        slot = append(new ComponentId.TaskId(plugin, OVERFLOW_CLASS, false), true, false);
        pluginOverflow.put(plugin, slot);
        return slot;
    }

    private MetricSlot append(ComponentId id, boolean overflow, boolean asyncCapable) {
        int next = size;
        AtomicReferenceArray<MetricSlot> t = table;
        if (next == t.length()) {
            AtomicReferenceArray<MetricSlot> bigger = new AtomicReferenceArray<>(next * 2);
            for (int i = 0; i < next; i++) {
                bigger.set(i, t.get(i));
            }
            table = bigger;
            t = bigger;
        }
        MetricSlot slot = new MetricSlot(next, id, overflow, asyncCapable);
        t.set(next, slot);
        size = next + 1;
        return slot;
    }
}
