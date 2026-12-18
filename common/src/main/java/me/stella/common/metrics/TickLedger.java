package me.stella.common.metrics;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;

/**
 * Ring of the last {@value #TICKS} ticks; each holds up to {@value #ENTRIES}
 * {@code (slotId, inTickNanos, outOfTickNanos, count)} entries, one per slot touched in that tick's window. A window runs
 * from the end of the previous tick to the end of this one, so work done before the tick starts (packet handling, for
 * example) is attributed to the tick it delayed. Preallocated, written only by the server thread, read by one reader at a time.
 *
 * <p>Seqlock protocol, per ring position {@code p = tickId & 63}. {@code seq[p]} holds the id of the tick whose data
 * the position currently contains, or -1 while it is being rewritten.
 * <ul>
 *   <li>Writer, {@link #begin}: opaque store {@code seq[p] = -1}, then {@code storeStoreFence}, then every data write
 *       (opaque stores). {@link #end}: opaque stores of the header, then a release store of {@code seq[p] = tickId},
 *       then a release store of {@link #latest}. The fence makes the invalidation visible before any overwritten
 *       datum; the release store publishes the data. Opaque stores keep each long untorn and un-hoisted and compile to
 *       plain moves on x86, so there is no volatile store and no CAS.</li>
 *   <li>Reader, {@link #copy}: acquire-load {@code seq[p]}, accept only if it equals the wanted tick, copy header and
 *       entries with opaque loads, {@code loadLoadFence}, re-read {@code seq[p]} and discard the copy unless it is
 *       unchanged. A copy that survives is therefore entirely from one tick.</li>
 * </ul>
 */
final class TickLedger {

    static final int TICKS = 64;
    static final int ENTRIES = 256;
    static final int STRIDE = 4;
    /** Required length of the array passed to {@link #copy}: 2 header longs, then up to ENTRIES quadruples. */
    static final int COPY_LENGTH = 2 + ENTRIES * STRIDE;

    private static final VarHandle LONGS = MethodHandles.arrayElementVarHandle(long[].class);
    private static final VarHandle LATEST;
    private static final VarHandle TRUNCATED_TOTAL;

    static {
        try {
            MethodHandles.Lookup l = MethodHandles.lookup();
            LATEST = l.findVarHandle(TickLedger.class, "latest", long.class);
            TRUNCATED_TOTAL = l.findVarHandle(TickLedger.class, "truncatedTotal", long.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final long[] seq = new long[TICKS];
    private final long[] tickNanos = new long[TICKS];
    private final long[] truncated = new long[TICKS];
    private final long[] used = new long[TICKS];
    private final long[] data = new long[TICKS * ENTRIES * STRIDE];

    @SuppressWarnings("unused") // accessed through LATEST
    private long latest;
    @SuppressWarnings("unused") // accessed through TRUNCATED_TOTAL
    private long truncatedTotal;

    // server thread only
    private int pos;
    private int count;
    private long dropped;

    TickLedger() {
        Arrays.fill(seq, -1L);
    }

    // ---- server thread ----

    void begin(long tickId) {
        int p = (int) (tickId & (TICKS - 1));
        LONGS.setOpaque(seq, p, -1L);
        VarHandle.storeStoreFence();
        pos = p;
        count = 0;
        dropped = 0L;
    }

    void touch(MetricSlot slot, long tickId, long nanos, boolean inTick) {
        if (slot.lastTickId == tickId) {
            int e = slot.lastEntry;
            if (e >= 0) {
                int b = (pos * ENTRIES + e) * STRIDE;
                int n = inTick ? b + 1 : b + 2;
                LONGS.setOpaque(data, n, data[n] + nanos);
                LONGS.setOpaque(data, b + 3, data[b + 3] + 1L);
            }
            return;
        }
        slot.lastTickId = tickId;
        if (count >= ENTRIES) {
            slot.lastEntry = -1;
            dropped++;
            return;
        }
        int e = count++;
        slot.lastEntry = e;
        int b = (pos * ENTRIES + e) * STRIDE;
        LONGS.setOpaque(data, b, (long) slot.id());
        LONGS.setOpaque(data, b + 1, inTick ? nanos : 0L);
        LONGS.setOpaque(data, b + 2, inTick ? 0L : nanos);
        LONGS.setOpaque(data, b + 3, 1L);
    }

    void end(long tickId, long nanos) {
        int p = pos;
        LONGS.setOpaque(tickNanos, p, nanos);
        LONGS.setOpaque(truncated, p, dropped);
        LONGS.setOpaque(used, p, (long) count);
        if (dropped != 0L) {
            TRUNCATED_TOTAL.setOpaque(this, (long) TRUNCATED_TOTAL.getOpaque(this) + dropped);
        }
        LONGS.setRelease(seq, p, tickId);
        LATEST.setRelease(this, tickId);
    }

    // ---- reader ----

    /** Highest tick id published so far (0 if none). */
    long latest() {
        return (long) LATEST.getAcquire(this);
    }

    /** Total number of slot first-touches dropped because a tick already held ENTRIES entries. */
    long truncatedTotal() {
        return (long) TRUNCATED_TOTAL.getOpaque(this);
    }

    /**
     * Copies a published tick into {@code out}: {@code out[0]} tick nanos, {@code out[1]} dropped slots, then
     * {@code (slotId, inTickNanos, outOfTickNanos, count)} quadruples. Returns the entry count, or -1 if the tick was never published or has
     * been overwritten (including while this call was copying). {@code out} must have {@link #COPY_LENGTH} elements.
     */
    int copy(long tickId, long[] out) {
        if (tickId <= 0L || out.length < COPY_LENGTH) {
            return -1;
        }
        int p = (int) (tickId & (TICKS - 1));
        long s1 = (long) LONGS.getAcquire(seq, p);
        if (s1 != tickId) {
            return -1;
        }
        out[0] = (long) LONGS.getOpaque(tickNanos, p);
        out[1] = (long) LONGS.getOpaque(truncated, p);
        long n = (long) LONGS.getOpaque(used, p);
        if (n < 0L || n > ENTRIES) {
            return -1;
        }
        int base = p * ENTRIES * STRIDE;
        int len = (int) n * STRIDE;
        for (int i = 0; i < len; i++) {
            out[2 + i] = (long) LONGS.getOpaque(data, base + i);
        }
        VarHandle.loadLoadFence();
        long s2 = (long) LONGS.getOpaque(seq, p);
        return s2 == s1 ? (int) n : -1;
    }
}
