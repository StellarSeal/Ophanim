package me.stella.common.metrics;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Objects;

/**
 * Hot-path accounting (plan 4.3 and 4.4). The server thread records into plain per-slot epochs; one reader drains
 * retired windows; every other thread records into per-slot striped accumulators.
 *
 * <p>Protocol. The server thread owns {@code activeIndex}. At a window boundary {@link #tryFlip} reads the volatile
 * {@code ackSeq}; if it equals the sequence the server last published, the server flips {@code activeIndex} and
 * volatile-writes {@code publishedSeq}. Otherwise it skips the flip (the window extends) and counts it. The retired
 * index is derived from the sequence: {@code (seq - 1) & 1}. The reader, which is the only thread allowed to call the
 * {@code drain*} and {@code release*} methods, reads {@code publishedSeq}, then snapshots {@code registry.size()},
 * aggregates and zeroes the retired epoch of every slot, and finally volatile-writes {@code ackSeq}.
 *
 * <p>Handles must reach the server thread with a happens-before edge (for example through the registry, a final field
 * or a volatile). Even without one nothing is lost: an epoch the reader did not see is drained the next time its index
 * is retired, because epochs are only ever zeroed after being drained.
 *
 * <p>Who may touch what:
 * <pre>
 * field                         writer                  reader                happens-before edge
 * ----------------------------  ----------------------  --------------------  ------------------------------------------
 * slot.main[i] fields/buckets   server (active i)       reader (retired i)    server: plain writes, then volatile write
 *                                                                             publishedSeq; reader: volatile read of it
 *                                                                             before reading. Reader zeroes, then volatile
 *                                                                             write ackSeq; server volatile-reads ackSeq in
 *                                                                             tryFlip before it re-activates that index.
 * activeIndex, phase, tickId,   server only             nobody                none needed (thread-confined)
 *  windowTicks/NanosSum,
 *  publishedLocal, flushedByFlip*,
 *  slot.lastTickId/lastEntry
 * pubTicks, pubTickNanos        server, before the      reader, after the     publishedSeq write/read; the server does not
 *                               publishedSeq write      publishedSeq read     overwrite them before the ackSeq read
 * publishedSeq (volatile)       server                  reader                volatile
 * ackSeq (volatile)             reader                  server (tryFlip,      volatile
 *                                                       flushOnStop)
 * stopped (volatile)            server (flushOnStop)    reader                volatile write in flushOnStop publishes every
 *                                                       (drainAfterStop)      earlier plain write, including both epochs
 * skippedSwaps                  server (opaque)         any (opaque)          none; monotonic counter, no ordering needed
 * ledger entries and seq        server (opaque +        reader                seqlock, see TickLedger
 *                               release seq)
 * slot.striped (volatile)       any off-thread (CAS)    reader                volatile; losers of the CAS discard theirs
 * StripedStats accumulators     any off-thread          reader                atomics (LongAdder, AtomicLongArray,
 *                                                                             LongAccumulator)
 * StripedStats.prev*,           reader only             reader                thread-confined to the single reader
 *  slot.tombstoneSeenSeq,
 *  lastDrainedSeq, stopDrained
 * slot.main / identity fields   constructor             any                   final fields, so safe publication is
 *                                                                             enough for a slot registered mid-window
 * </pre>
 *
 * <p>* {@code flushedByFlip} is written before the {@code stopped} write and read by the reader after it.
 *
 * <p>The server thread must not call a drain method and the reader must not call a server method. A late reader never
 * tears or merges buffers: the server only skips flips. Every sample ends up in exactly one drained epoch.
 */
public final class MetricEngine {

    public static final int DEFAULT_TICKS_PER_WINDOW = 20;

    /** Phases. Only {@link #IN_TICK} counts as in-tick time; every other value feeds {@code outOfTickNanos}. */
    public static final int IDLE_WAIT = 0;
    public static final int PRE_TICK_DRAIN = 1;
    public static final int IN_TICK = 2;

    /** Receives one retired window. All arrays passed in are live engine memory, valid only during the call. */
    public interface WindowSink {
        /** Called once per drained window before any slot. {@code ticks} and {@code tickNanos} cover that window. */
        default void windowStart(long seq, int ticks, long tickNanos) {
        }

        /** Called only for slots with at least one sample in the window. Copy or add {@code buckets}; do not keep it. */
        void slot(MetricSlot slot, long count, long totalNanos, long maxNanos, long inTickNanos, long outOfTickNanos,
                  long[] buckets);
    }

    /** Receives growth of the striped accumulators since the previous read. */
    public interface StripedSink {
        /**
         * {@code maxNanos} is the maximum since the previous read (0 if none). {@code bucketDeltas} is reader scratch
         * space, valid only during the call. Counts, totals and buckets are read independently, so a single delta
         * can hold a sample in one and not yet in another; the sum over all deltas is exact once writers pause.
         */
        void delta(MetricSlot slot, long count, long totalNanos, long maxNanos, long[] bucketDeltas);
    }

    private static final VarHandle SKIPPED;

    static {
        try {
            SKIPPED = MethodHandles.lookup().findVarHandle(MetricEngine.class, "skippedSwaps", long.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final MetricRegistry registry;
    private final Thread serverThread;
    private final int ticksPerWindow;
    private final TickLedger ledger = new TickLedger();

    // server thread only
    private int activeIndex;
    private int phase = IDLE_WAIT;
    private long tickId = 1L; // the ledger window currently being filled
    private int windowTicks;
    private long windowTickNanos;
    private long publishedLocal;
    private boolean flushedByFlip;

    private long pubTicks;
    private long pubTickNanos;
    private volatile long publishedSeq;
    private volatile long ackSeq;
    private volatile boolean stopped;
    @SuppressWarnings("unused") // accessed through SKIPPED
    private long skippedSwaps;

    // reader only
    private long lastDrainedSeq;
    private boolean stopDrained;
    private final long[] stripedScratch = new long[LogLinearHistogram.BUCKETS];

    public MetricEngine(MetricRegistry registry, int ticksPerWindow, Thread serverThread) {
        if (ticksPerWindow < 1) {
            throw new IllegalArgumentException("ticksPerWindow must be >= 1");
        }
        this.registry = Objects.requireNonNull(registry, "registry");
        this.serverThread = Objects.requireNonNull(serverThread, "serverThread");
        this.ticksPerWindow = ticksPerWindow;
        ledger.begin(tickId);
    }

    public MetricEngine(MetricRegistry registry, Thread serverThread) {
        this(registry, DEFAULT_TICKS_PER_WINDOW, serverThread);
    }

    public MetricRegistry registry() {
        return registry;
    }

    public int ticksPerWindow() {
        return ticksPerWindow;
    }

    // ------------------------------------------------------------------ record

    /**
     * Records one duration. Server thread: plain writes into the active epoch. Any other thread: striped path. Negative
     * durations count as 0. Never throws for bad input.
     */
    public void record(MetricSlot slot, long nanos) {
        if (nanos < 0L) {
            nanos = 0L;
        }
        if (Thread.currentThread() == serverThread) {
            MainEpoch e = slot.main[activeIndex];
            e.count++;
            e.totalNanos += nanos;
            if (nanos > e.maxNanos) {
                e.maxNanos = nanos;
            }
            boolean inTick = phase == IN_TICK;
            if (inTick) {
                e.inTickNanos += nanos;
            } else {
                e.outOfTickNanos += nanos;
            }
            ledger.touch(slot, tickId, nanos, inTick);
            e.buckets[LogLinearHistogram.index(nanos)]++;
        } else {
            slot.stripedOrCreate().record(nanos);
        }
    }

    // ------------------------------------------------------------ server thread

    /** Server thread only. Collectors call this at ServerTickStart. */
    public void onTickStart() {
        phase = IN_TICK;
    }

    /** Server thread only. Closes the tick, and flips when the window is full. */
    public void onTickEnd(long tickNanos) {
        phase = IDLE_WAIT;
        rollLedger(tickNanos);
        windowTicks++;
        windowTickNanos += tickNanos < 0L ? 0L : tickNanos;
        if (windowTicks >= ticksPerWindow) {
            tryFlip();
        }
    }

    /** Server thread only. Heartbeat fallback: counts as one tick of unknown (0) duration. */
    public void onHeartbeat() {
        rollLedger(0L);
        if (++windowTicks >= ticksPerWindow) {
            tryFlip();
        }
    }

    private void rollLedger(long tickNanos) {
        ledger.end(tickId, tickNanos);
        ledger.begin(++tickId);
    }

    /** Server thread only. Collectors may set {@link #PRE_TICK_DRAIN} or {@link #IDLE_WAIT} between ticks. */
    public void setPhase(int phase) {
        this.phase = phase;
    }

    /** Server thread only. Flips if the reader acked the last window; otherwise counts a skipped swap. */
    public boolean tryFlip() {
        if (ackSeq != publishedLocal) {
            SKIPPED.setOpaque(this, (long) SKIPPED.getOpaque(this) + 1L);
            return false;
        }
        flip();
        return true;
    }

    private void flip() {
        pubTicks = windowTicks;
        pubTickNanos = windowTickNanos;
        windowTicks = 0;
        windowTickNanos = 0L;
        activeIndex ^= 1;
        publishedSeq = ++publishedLocal;
    }

    /**
     * Server thread only, last call before it stops recording. Publishes the partial window if the previous one was
     * acked; either way the single volatile write to {@code stopped} makes every plain write visible to
     * {@link #drainAfterStop}. No record or tick call may follow.
     */
    public void flushOnStop() {
        if (ackSeq == publishedLocal) {
            flip();
            flushedByFlip = true;
        }
        stopped = true;
    }

    // ------------------------------------------------------------------ reader

    /** Number of flips skipped because the reader was late. Any thread. */
    public long skippedSwaps() {
        return (long) SKIPPED.getOpaque(this);
    }

    /** Number of slot first-touches dropped by the ledger because a tick overflowed it. Any thread. */
    public long ledgerTruncations() {
        return ledger.truncatedTotal();
    }

    /** Latest ledger tick id published (0 if none). Any single reader. */
    public long latestLedgerTick() {
        return ledger.latest();
    }

    /** Length required of the array given to {@link #copyLedgerTick}. */
    public static int ledgerCopyLength() {
        return TickLedger.COPY_LENGTH;
    }

    /**
     * Copies a ledger tick (layout in {@link TickLedger#copy}): returns the entry count, or -1 if the tick was
     * overwritten or never published. Never returns a torn copy.
     */
    public int copyLedgerTick(long tickId, long[] out) {
        return ledger.copy(tickId, out);
    }

    /**
     * Reader only. Drains the published window if there is an unacked one: feeds every non-empty slot to
     * {@code sink}, zeroes the retired epochs, then acks. Returns the drained sequence, or 0 if there was none.
     * If the sink throws, the window is still zeroed and acked and the first exception is rethrown afterwards.
     */
    public long drainWindow(WindowSink sink) {
        long seq = publishedSeq;
        if (seq == ackSeq) {
            return 0L;
        }
        int size = registry.size(); // after the publishedSeq read: slots registered later wait for the next window
        Throwable failure = drainEpoch((int) ((seq - 1L) & 1L), size, seq, pubTicks, pubTickNanos, sink, null, true);
        lastDrainedSeq = seq;
        ackSeq = seq;
        rethrow(failure);
        return seq;
    }

    /**
     * Reader only, after {@link #flushOnStop} returned on the server thread. Consumes whatever is left in both epochs
     * (an unacked retired window and the unpublished partial one), zeroing them. Returns false, doing nothing, if
     * the server thread has not stopped yet; a second successful call drains nothing.
     */
    public boolean drainAfterStop(WindowSink sink) {
        if (!stopped) {
            return false;
        }
        if (stopDrained) {
            return true;
        }
        stopDrained = true;
        long seq = publishedSeq;
        int size = registry.size();
        Throwable failure = null;
        if (seq != ackSeq) {
            failure = drainEpoch((int) ((seq - 1L) & 1L), size, seq, pubTicks, pubTickNanos, sink, null, true);
            lastDrainedSeq = seq;
            ackSeq = seq;
        }
        failure = drainEpoch(activeIndex, size, seq + 1L, windowTicks, windowTickNanos, sink, failure, !flushedByFlip);
        lastDrainedSeq = seq + 1L;
        rethrow(failure);
        return true;
    }

    private Throwable drainEpoch(int index, int size, long seq, long ticks, long tickNanos, WindowSink sink,
                                 Throwable failure, boolean announce) {
        if (announce) {
            try {
                sink.windowStart(seq, (int) ticks, tickNanos);
            } catch (Throwable t) {
                failure = failure == null ? t : failure;
            }
        }
        for (int i = 0; i < size; i++) {
            MetricSlot slot = registry.get(i);
            if (slot == null) {
                continue;
            }
            if (slot.tombstoneSeenSeq == 0L && slot.isTombstoned()) {
                slot.tombstoneSeenSeq = seq;
            }
            MainEpoch e = slot.main[index];
            if (e.count != 0L) {
                try {
                    sink.slot(slot, e.count, e.totalNanos, e.maxNanos, e.inTickNanos, e.outOfTickNanos, e.buckets);
                } catch (Throwable t) {
                    failure = failure == null ? t : failure;
                } finally {
                    e.reset();
                }
            }
        }
        return failure;
    }

    /**
     * Reader only. Reports growth of every striped slot since the previous call. Safe at any time, before or after
     * the server thread stops. Returns how many slots reported.
     */
    public int drainStriped(StripedSink sink) {
        int size = registry.size();
        int reported = 0;
        Throwable failure = null;
        for (int i = 0; i < size; i++) {
            MetricSlot slot = registry.get(i);
            StripedStats s = slot == null ? null : slot.striped();
            if (s == null) {
                continue;
            }
            long c = s.count.sum();
            long t = s.total.sum();
            long max = s.max.getThenReset();
            boolean any = c != s.prevCount || t != s.prevTotal || max != 0L;
            for (int b = 0; b < LogLinearHistogram.BUCKETS; b++) {
                long v = s.buckets.get(b);
                long d = v - s.prevBuckets[b];
                stripedScratch[b] = d;
                s.prevBuckets[b] = v;
                any |= d != 0L;
            }
            long dc = c - s.prevCount;
            long dt = t - s.prevTotal;
            s.prevCount = c;
            s.prevTotal = t;
            if (any) {
                reported++;
                try {
                    sink.delta(slot, dc, dt, max, stripedScratch);
                } catch (Throwable ex) {
                    failure = failure == null ? ex : failure;
                }
            }
        }
        rethrow(failure);
        return reported;
    }

    /**
     * Reader only. Releases tombstoned slots that are retired: the tombstone was observed while draining some window
     * {@code w}, window {@code w + 1} (flipped after the observation) has been drained, and no striped sample is
     * pending. Call {@link #drainStriped} first so pending striped growth has been reported. Returns the number
     * released. A writer that still holds a released handle writes into memory nobody reads.
     */
    public int releaseRetired() {
        int size = registry.size();
        int released = 0;
        for (int i = 1; i < size; i++) {
            MetricSlot slot = registry.get(i);
            if (slot == null || slot.tombstoneSeenSeq == 0L || slot.tombstoneSeenSeq >= lastDrainedSeq
                    || !stripedQuiescent(slot.striped())) {
                continue;
            }
            if (registry.release(slot)) {
                released++;
            }
        }
        return released;
    }

    private static boolean stripedQuiescent(StripedStats s) {
        if (s == null) {
            return true;
        }
        if (s.count.sum() != s.prevCount || s.total.sum() != s.prevTotal || s.max.get() != 0L) {
            return false;
        }
        for (int b = 0; b < LogLinearHistogram.BUCKETS; b++) {
            if (s.buckets.get(b) != s.prevBuckets[b]) {
                return false;
            }
        }
        return true;
    }

    private static void rethrow(Throwable t) {
        if (t instanceof RuntimeException re) {
            throw re;
        }
        if (t instanceof Error err) {
            throw err;
        }
        if (t != null) {
            throw new IllegalStateException(t);
        }
    }
}
