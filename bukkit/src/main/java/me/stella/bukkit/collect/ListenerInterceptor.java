package me.stella.bukkit.collect;

import me.stella.common.metrics.MetricEngine;
import me.stella.common.metrics.MetricSlot;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.plugin.TimedRegisteredListener;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;

/**
 * Wraps registered listeners with {@link OphanimTimedExecutor}. All methods are meant for the server thread.
 *
 * <p>Strategies:
 * <ul>
 *   <li>{@link Strategy#EXECUTOR_SWAP}: writes {@code RegisteredListener.executor} reflectively. The object stays in
 *       the list, so unregister by listener, plugin, {@code unregisterAll} and by the original object all keep
 *       working. The server reads the field on every {@code callEvent}, so it sees the new value with no server-side
 *       change (the write happens on the server thread, the only reader of these fields).</li>
 *   <li>{@link Strategy#LIST_REPLACEMENT}: under {@code synchronized (handlerList)} the element is replaced at the same
 *       index by an {@link OphanimRegisteredListener} and the baked array is nulled. Order, cancellation and
 *       unregister by listener or plugin are unchanged. <b>Accepted exception:</b> {@code HandlerList.unregister(
 *       RegisteredListener)} called with the original object no longer matches the replacement. Only plain
 *       {@code RegisteredListener} elements are replaced; subclasses (including {@code TimedRegisteredListener})
 *       are skipped and counted, since a replacement would drop their state.</li>
 * </ul>
 * The swap is used when {@code preferExecutorSwap} is set and the reflective write works; the first failed write
 * switches this interceptor to list replacement for good.
 *
 * <p>Not wrapped (and counted): listeners matched by the exclude predicate (ours), listeners already wrapped, and
 * {@code RegisteredListener} subclasses that override {@code callEvent} other than {@code TimedRegisteredListener}
 * (whose {@code callEvent} calls {@code super.callEvent}, so it runs the executor).
 *
 * <p>Plugin references held: the {@code originals} map (original listener -> original executor, and for replacement
 * the list and replacement). The owner must call {@link #release(Plugin)} when a plugin is disabled, {@link #prune} on every
 * sweep (plugins may register and unregister listeners all the time, one per open menu for example) and
 * {@link #restore()} at stop. Nothing else here retains plugin objects; the engine, registry slots and gate hold strings and numbers.
 */
public final class ListenerInterceptor {

    public enum Strategy { EXECUTOR_SWAP, LIST_REPLACEMENT }

    /** Result of one wrap pass over a list. */
    public record PassResult(int wrapped, int alreadyWrapped, int skipped, int failed) {
    }

    /** Result of {@link #restore()}. {@code gone}: no longer registered, nothing to restore. */
    public record RestoreResult(int restored, int gone, int notRestorable) {
    }

    /** Cumulative counts. {@code notRestorable} is updated by {@link #restore()}. */
    public record Coverage(Strategy strategy, int wrapped, int skippedCustomCallEvent, int skippedSubclass,
                           int skippedExcluded, int failed, int notRestorable, boolean swapFellBack) {
    }

    private static final class Entry {
        final RegisteredListener original;
        final EventExecutor originalExecutor;
        final EventExecutor ours;
        final HandlerList list;                 // null for executor swap
        final RegisteredListener replacement;   // null for executor swap

        Entry(RegisteredListener original, EventExecutor ours, HandlerList list, RegisteredListener replacement) {
            this.original = original;
            this.originalExecutor = ((OphanimTimedExecutor) ours).delegate();
            this.ours = ours;
            this.list = list;
            this.replacement = replacement;
        }
    }

    private record Prepared(RegisteredListener original, OphanimTimedExecutor timed) {
    }

    private final MetricEngine engine;
    private final RecordingGate gate;
    private final Predicate<RegisteredListener> exclude;
    private final boolean preferSwap;
    private final Field executorField;
    private final Field handlersField;
    private final Field slotsField;

    private final ReentrantLock lock = new ReentrantLock();
    private final Map<RegisteredListener, Entry> originals = new IdentityHashMap<>();
    private boolean swapBroken;
    private int wrapped;
    private int skippedCustomCallEvent;
    private int skippedSubclass;
    private int skippedExcluded;
    private int failed;
    private int notRestorable;

    public ListenerInterceptor(MetricEngine engine, RecordingGate gate, boolean preferExecutorSwap,
                               Predicate<RegisteredListener> exclude) {
        this(engine, gate, preferExecutorSwap, exclude, field(RegisteredListener.class, "executor"));
    }

    /** Test hook: a field that cannot be written to the executor makes the swap fail and forces the fallback. */
    ListenerInterceptor(MetricEngine engine, RecordingGate gate, boolean preferExecutorSwap,
                        Predicate<RegisteredListener> exclude, Field executorField) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.gate = Objects.requireNonNull(gate, "gate");
        this.exclude = Objects.requireNonNull(exclude, "exclude");
        this.executorField = executorField;
        this.handlersField = field(HandlerList.class, "handlers");
        this.slotsField = field(HandlerList.class, "handlerslots");
        boolean replacementPossible = handlersField != null && slotsField != null;
        this.preferSwap = preferExecutorSwap && executorField != null;
        if (!preferSwap && !replacementPossible) {
            throw new IllegalStateException("neither executor swap nor list replacement is available");
        }
    }

    private static Field field(Class<?> c, String name) {
        try {
            Field f = c.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            return null;
        }
    }

    public Strategy strategy() {
        lock.lock();
        try {
            return preferSwap && !swapBroken ? Strategy.EXECUTOR_SWAP : Strategy.LIST_REPLACEMENT;
        } finally {
            lock.unlock();
        }
    }

    public Coverage coverage() {
        lock.lock();
        try {
            return new Coverage(preferSwap && !swapBroken ? Strategy.EXECUTOR_SWAP : Strategy.LIST_REPLACEMENT,
                    wrapped, skippedCustomCallEvent, skippedSubclass, skippedExcluded, failed, notRestorable,
                    preferSwap && swapBroken);
        } finally {
            lock.unlock();
        }
    }

    /** Number of listeners currently tracked for restoration. */
    public int trackedCount() {
        lock.lock();
        try {
            return originals.size();
        } finally {
            lock.unlock();
        }
    }

    /** Wraps every not yet wrapped listener of the list. */
    public PassResult wrap(HandlerList list) {
        RegisteredListener[] snapshot = list.getRegisteredListeners();
        int already = 0;
        int skipped = 0;
        int failedHere = 0;
        List<RegisteredListener> candidates = new ArrayList<>(snapshot.length);
        lock.lock();
        try {
            for (RegisteredListener rl : snapshot) {
                if (rl instanceof OphanimRegisteredListener || rl.getExecutor() instanceof OphanimTimedExecutor
                        || originals.containsKey(rl)) {
                    already++;
                } else if (exclude.test(rl)) {
                    skippedExcluded++;
                    skipped++;
                } else if (overridesCallEvent(rl.getClass())) {
                    skippedCustomCallEvent++;
                    skipped++;
                } else {
                    candidates.add(rl);
                }
            }
        } finally {
            lock.unlock();
        }
        int wrappedHere = 0;
        List<Prepared> leftovers = new ArrayList<>();
        boolean swap = strategy() == Strategy.EXECUTOR_SWAP;
        for (RegisteredListener rl : candidates) {
            Prepared p = prepare(rl);
            if (p == null) {
                failedHere++;
                continue;
            }
            if (swap) {
                try {
                    executorField.set(rl, p.timed());
                    track(new Entry(rl, p.timed(), null, null));
                    wrappedHere++;
                    continue;
                } catch (Throwable t) {
                    lock.lock();
                    try {
                        swapBroken = true;
                    } finally {
                        lock.unlock();
                    }
                    swap = false;
                }
            }
            leftovers.add(p);
        }
        if (!leftovers.isEmpty()) {
            int[] r = replace(list, leftovers);
            wrappedHere += r[0];
            skipped += r[1];
            failedHere += r[2];
        }
        lock.lock();
        try {
            failed += failedHere;
        } finally {
            lock.unlock();
        }
        return new PassResult(wrappedHere, already, skipped, failedHere);
    }

    private Prepared prepare(RegisteredListener rl) {
        try {
            EventExecutor original = rl.getExecutor();
            ListenerIdentity.Identity id = ListenerIdentity.resolve(rl, original);
            MetricSlot slot = engine.registry().register(id.id());
            return new Prepared(rl, new OphanimTimedExecutor(original, slot, id.declaredEvent(), engine, gate));
        } catch (Throwable t) {
            return null;
        }
    }

    private void track(Entry e) {
        lock.lock();
        try {
            originals.put(e.original, e);
            wrapped++;
        } finally {
            lock.unlock();
        }
    }

    /** Returns {wrapped, skipped, failed}. */
    @SuppressWarnings("unchecked")
    private int[] replace(HandlerList list, List<Prepared> prepared) {
        int done = 0;
        int skipped = 0;
        int failedHere = 0;
        List<Entry> entries = new ArrayList<>();
        try {
            EnumMap<EventPriority, ArrayList<RegisteredListener>> slots =
                    (EnumMap<EventPriority, ArrayList<RegisteredListener>>) slotsField.get(list);
            boolean changed = false;
            synchronized (list) {
                for (Prepared p : prepared) {
                    RegisteredListener original = p.original();
                    if (original.getClass() != RegisteredListener.class) {
                        skipped++;
                        lock.lock();
                        try {
                            skippedSubclass++;
                        } finally {
                            lock.unlock();
                        }
                        continue;
                    }
                    ArrayList<RegisteredListener> l = slots.get(original.getPriority());
                    int i = indexOfIdentity(l, original);
                    if (i < 0) {
                        failedHere++;
                        continue;
                    }
                    RegisteredListener wrapper = new OphanimRegisteredListener(original, p.timed());
                    l.set(i, wrapper);
                    changed = true;
                    entries.add(new Entry(original, p.timed(), list, wrapper));
                    done++;
                }
                if (changed) {
                    handlersField.set(list, null);
                }
            }
        } catch (Throwable t) {
            failedHere += prepared.size() - done - skipped - failedHere;
        }
        lock.lock();
        try {
            for (Entry e : entries) {
                originals.put(e.original, e);
                wrapped++;
            }
        } finally {
            lock.unlock();
        }
        return new int[] {done, skipped, failedHere};
    }

    private static int indexOfIdentity(List<RegisteredListener> l, RegisteredListener target) {
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i) == target) {
                return i;
            }
        }
        return -1;
    }

    private static boolean overridesCallEvent(Class<?> c) {
        for (Class<?> k = c; k != null && k != RegisteredListener.class && k != TimedRegisteredListener.class;
             k = k.getSuperclass()) {
            try {
                k.getDeclaredMethod("callEvent", Event.class);
                return true;
            } catch (NoSuchMethodException ignored) {
                // keep walking
            }
        }
        return false;
    }

    /**
     * Server thread. Puts back exactly what was there, but only where the current value is still ours; anything a
     * third party installed after us is left alone and counted as not restorable. Clears the tracking map.
     */
    public RestoreResult restore() {
        List<Entry> all;
        lock.lock();
        try {
            all = new ArrayList<>(originals.values());
            originals.clear();
        } finally {
            lock.unlock();
        }
        int restored = 0;
        int gone = 0;
        int stuck = 0;
        for (Entry e : all) {
            int r = e.list == null ? restoreSwap(e) : restoreReplacement(e);
            if (r > 0) {
                restored++;
            } else if (r == 0) {
                gone++;
            } else {
                stuck++;
            }
        }
        lock.lock();
        try {
            notRestorable += stuck;
        } finally {
            lock.unlock();
        }
        return new RestoreResult(restored, gone, stuck);
    }

    /** 1 restored, -1 not restorable. */
    private int restoreSwap(Entry e) {
        if (e.original.getExecutor() != e.ours) {
            return -1;
        }
        try {
            executorField.set(e.original, e.originalExecutor);
            return 1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 1 restored, 0 gone, -1 not restorable. */
    @SuppressWarnings("unchecked")
    private int restoreReplacement(Entry e) {
        try {
            EnumMap<EventPriority, ArrayList<RegisteredListener>> slots =
                    (EnumMap<EventPriority, ArrayList<RegisteredListener>>) slotsField.get(e.list);
            synchronized (e.list) {
                ArrayList<RegisteredListener> l = slots.get(e.replacement.getPriority());
                int i = indexOfIdentity(l, e.replacement);
                if (i >= 0) {
                    l.set(i, e.original);
                    handlersField.set(e.list, null);
                    return 1;
                }
                for (RegisteredListener other : l) {
                    if (other.getListener() == e.replacement.getListener()
                            && other.getPlugin().equals(e.replacement.getPlugin())) {
                        return -1; // somebody replaced our element
                    }
                }
                return 0;
            }
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Server thread. Forgets entries whose listener is no longer registered in any of {@code lists}, which must be
     * every live list ({@code HandlerList.getHandlerLists()}). Without this, listeners a plugin unregisters itself
     * would stay reachable until the plugin is disabled. Returns the number dropped.
     */
    public int prune(Collection<HandlerList> lists) {
        Set<RegisteredListener> registered = Collections.newSetFromMap(new IdentityHashMap<>());
        for (HandlerList list : lists) {
            Collections.addAll(registered, list.getRegisteredListeners());
        }
        lock.lock();
        try {
            int before = originals.size();
            originals.values().removeIf(e -> !registered.contains(e.replacement == null ? e.original : e.replacement));
            return before - originals.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Forgets everything tracked for the plugin without touching the server's lists (the server unregisters a disabled
     * plugin's listeners itself). Releases the references this class holds to the plugin. Returns the number dropped.
     */
    public int release(Plugin plugin) {
        int n = 0;
        lock.lock();
        try {
            Iterator<Entry> it = originals.values().iterator();
            while (it.hasNext()) {
                if (it.next().original.getPlugin().equals(plugin)) {
                    it.remove();
                    n++;
                }
            }
        } finally {
            lock.unlock();
        }
        return n;
    }
}
