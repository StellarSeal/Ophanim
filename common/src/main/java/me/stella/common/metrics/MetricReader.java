package me.stella.common.metrics;

import me.stella.common.logging.session.JsonEncoder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * The single reader of a {@link MetricEngine} (plan 4.6). {@link #poll} drains retired windows and striped deltas into
 * per-slot interval aggregates; {@link #report} turns them into JSON lines and starts a new interval; {@link #finish}
 * performs the exact final drain at shutdown. All methods are serialized by one {@link ReentrantLock}: the periodic
 * path uses {@code tryLock} and skips when busy, so it never overlaps the final drain. Everything here runs off the
 * server thread and may allocate.
 *
 * <p>Output records (every one carries {@code intervalStartMillis} and {@code intervalEndMillis}, epoch millis; all
 * values are per interval unless the field name says {@code Total}):
 * <ul>
 *   <li>{@code metric}: one per slot with {@code count > 0}, top-N by {@code inTickNanos}. {@code count},
 *       {@code totalNanos}, {@code maxNanos}, {@code meanNanos} and the percentiles cover every sample of the slot,
 *       server-thread and striped. {@code totalNanos == inTickNanos + outOfTickNanos + asyncNanos}; {@code asyncCount}
 *       and {@code asyncNanos} are the striped part and never count towards MSPT. The EWMA (alpha 0.2) runs over the
 *       mean of each drained window (a striped read counts as one window); {@code ewmaMeanNanos} is its value after
 *       the last window of the interval and {@code ewmaDriftNanos} is that window's mean minus the EWMA before it.</li>
 *   <li>{@code plugin_rollup}: one per plugin over every slot with samples, including those cut by the top-N.</li>
 *   <li>{@code engine}: one per interval; counts of cut slots, {@code skippedSwapAttempts} (flip attempts skipped
 *       because the reader was late, one per tick; not lost windows), overflow registrations, ledger truncations.</li>
 * </ul>
 * Percentiles are bucket midpoints of the interval histogram (relative error about 1/16), clamped to the maximum.
 */
public final class MetricReader {

    public static final int DEFAULT_TOP_N = 200;
    public static final double EWMA_ALPHA = 0.2;

    private static final class Agg {
        final MetricSlot slot;
        long count;
        long totalNanos;
        long maxNanos;
        long inTickNanos;
        long outOfTickNanos;
        long asyncCount;
        long asyncNanos;
        long[] buckets;
        double ewma;
        boolean ewmaSeeded;
        double lastDrift;

        Agg(MetricSlot slot) {
            this.slot = slot;
        }

        long[] buckets() {
            if (buckets == null) {
                buckets = new long[LogLinearHistogram.BUCKETS];
            }
            return buckets;
        }

        void observeWindowMean(long count, long totalNanos) {
            if (count <= 0L) {
                return;
            }
            double mean = (double) totalNanos / count;
            if (!ewmaSeeded) {
                ewma = mean;
                ewmaSeeded = true;
                lastDrift = 0.0;
            } else {
                lastDrift = mean - ewma;
                ewma += EWMA_ALPHA * lastDrift;
            }
        }

        void resetInterval() {
            count = 0L;
            totalNanos = 0L;
            maxNanos = 0L;
            inTickNanos = 0L;
            outOfTickNanos = 0L;
            asyncCount = 0L;
            asyncNanos = 0L;
            if (buckets != null) {
                Arrays.fill(buckets, 0L);
            }
        }
    }

    private final class Sinks implements MetricEngine.WindowSink, MetricEngine.StripedSink {
        @Override
        public void windowStart(long seq, int ticks, long tickNanos) {
            windowsDrained++;
            intervalTicks += ticks;
            intervalTickNanos += tickNanos;
        }

        @Override
        public void slot(MetricSlot slot, long count, long totalNanos, long maxNanos, long inTickNanos,
                         long outOfTickNanos, long[] buckets) {
            Agg a = agg(slot);
            a.count += count;
            a.totalNanos += totalNanos;
            a.maxNanos = Math.max(a.maxNanos, maxNanos);
            a.inTickNanos += inTickNanos;
            a.outOfTickNanos += outOfTickNanos;
            long[] h = a.buckets();
            for (int i = 0; i < h.length; i++) {
                h[i] += buckets[i];
            }
            a.observeWindowMean(count, totalNanos);
        }

        @Override
        public void delta(MetricSlot slot, long count, long totalNanos, long maxNanos, long[] bucketDeltas) {
            Agg a = agg(slot);
            a.count += count;
            a.totalNanos += totalNanos;
            a.maxNanos = Math.max(a.maxNanos, maxNanos);
            a.asyncCount += count;
            a.asyncNanos += totalNanos;
            long[] h = a.buckets();
            for (int i = 0; i < h.length; i++) {
                h[i] += bucketDeltas[i];
            }
            a.observeWindowMean(count, totalNanos);
        }
    }

    private final MetricEngine engine;
    private final Consumer<String> sink;
    private final int topN;
    private final ReentrantLock lock = new ReentrantLock();
    private final Sinks sinks = new Sinks();
    private final Map<Integer, Agg> aggs = new HashMap<>();

    // guarded by lock
    private boolean finished;
    private long intervalStartMillis;
    private long windowsDrained;
    private long intervalTicks;
    private long intervalTickNanos;
    private long slotsReleased;
    private long prevSkipped;
    private long prevOverflow;
    private long prevTruncations;

    public MetricReader(MetricEngine engine, Consumer<String> sink) {
        this(engine, sink, DEFAULT_TOP_N);
    }

    public MetricReader(MetricEngine engine, Consumer<String> sink, int topN) {
        if (topN < 1) {
            throw new IllegalArgumentException("topN must be >= 1");
        }
        this.engine = Objects.requireNonNull(engine, "engine");
        this.sink = Objects.requireNonNull(sink, "sink");
        this.topN = topN;
        this.intervalStartMillis = System.currentTimeMillis();
    }

    private Agg agg(MetricSlot slot) {
        return aggs.computeIfAbsent(slot.id(), id -> new Agg(slot));
    }

    /**
     * Periodic entry point: drains, then reports if {@code report} is set. Returns false without doing anything if
     * another call holds the lock or {@link #finish} already ran.
     */
    public boolean poll(boolean report) {
        if (!lock.tryLock()) {
            return false;
        }
        try {
            if (finished) {
                return false;
            }
            drain();
            if (report) {
                report(false);
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Final drain and report ({@code "final":true} on the engine record). Call after the server thread ran
     * {@link MetricEngine#flushOnStop()}; blocks for an in-flight {@link #poll}. Idempotent. Returns true if the
     * engine had stopped, so the report is exact; false means server-thread samples of unpublished epochs are missing.
     */
    public boolean finish() {
        lock.lock();
        try {
            if (finished) {
                return true;
            }
            finished = true;
            engine.drainWindow(sinks);
            engine.drainStriped(sinks);
            boolean exact = engine.drainAfterStop(sinks);
            engine.drainStriped(sinks);
            report(true);
            return exact;
        } finally {
            lock.unlock();
        }
    }

    private void drain() {
        engine.drainWindow(sinks);
        engine.drainStriped(sinks);
        slotsReleased += engine.releaseRetired();
    }

    private void report(boolean last) {
        long end = Math.max(System.currentTimeMillis(), intervalStartMillis);
        List<Agg> active = new ArrayList<>();
        for (Agg a : aggs.values()) {
            if (a.count > 0L) {
                active.add(a);
            }
        }
        active.sort(Comparator.<Agg>comparingLong(a -> -a.inTickNanos)
                .thenComparingLong(a -> -a.totalNanos)
                .thenComparingInt(a -> a.slot.id()));

        Map<String, long[]> rollups = new TreeMap<>(); // count, total, inTick, outOfTick, asyncCount, asyncNanos, max, slots
        for (Agg a : active) {
            long[] r = rollups.computeIfAbsent(a.slot.component().plugin(), k -> new long[8]);
            r[0] += a.count;
            r[1] += a.totalNanos;
            r[2] += a.inTickNanos;
            r[3] += a.outOfTickNanos;
            r[4] += a.asyncCount;
            r[5] += a.asyncNanos;
            r[6] = Math.max(r[6], a.maxNanos);
            r[7]++;
        }

        int shown = Math.min(topN, active.size());
        for (int i = 0; i < shown; i++) {
            emit(metricRecord(active.get(i), end));
        }
        for (Map.Entry<String, long[]> e : rollups.entrySet()) {
            long[] r = e.getValue();
            emit(interval("plugin_rollup", end)
                    .field("plugin", e.getKey())
                    .field("slots", r[7])
                    .field("count", r[0])
                    .field("totalNanos", r[1])
                    .field("maxNanos", r[6])
                    .field("inTickNanos", r[2])
                    .field("outOfTickNanos", r[3])
                    .field("asyncCount", r[4])
                    .field("asyncNanos", r[5])
                    .build());
        }

        long skipped = engine.skippedSwaps();
        long overflow = engine.registry().overflowRegistrations();
        long truncations = engine.ledgerTruncations();
        emit(interval("engine", end)
                .field("final", last)
                .field("windowsDrained", windowsDrained)
                .field("ticks", intervalTicks)
                .field("tickNanos", intervalTickNanos)
                .field("topN", (long) topN)
                .field("slotsReported", (long) shown)
                .field("slotsCut", (long) (active.size() - shown))
                .field("slotsRegistered", (long) engine.registry().size())
                .field("slotsReleased", slotsReleased)
                .field("skippedSwapAttempts", skipped - prevSkipped)
                .field("skippedSwapAttemptsTotal", skipped)
                .field("overflowRegistrations", overflow - prevOverflow)
                .field("overflowRegistrationsTotal", overflow)
                .field("ledgerTruncations", truncations - prevTruncations)
                .field("ledgerTruncationsTotal", truncations)
                .build());

        prevSkipped = skipped;
        prevOverflow = overflow;
        prevTruncations = truncations;
        windowsDrained = 0L;
        intervalTicks = 0L;
        intervalTickNanos = 0L;
        slotsReleased = 0L;
        intervalStartMillis = end;
        var it = aggs.values().iterator();
        while (it.hasNext()) {
            Agg a = it.next();
            a.resetInterval();
            if (engine.registry().get(a.slot.id()) == null) {
                it.remove(); // released: no sample can arrive any more
            }
        }
    }

    private JsonEncoder interval(String type, long end) {
        return JsonEncoder.object()
                .field("type", type)
                .field("intervalStartMillis", intervalStartMillis)
                .field("intervalEndMillis", end);
    }

    private String metricRecord(Agg a, long end) {
        MetricSlot slot = a.slot;
        ComponentId id = slot.component();
        JsonEncoder j = interval("metric", end)
                .field("slotId", (long) slot.id())
                .field("overflow", slot.isOverflow())
                .field("plugin", id.plugin());
        switch (id) {
            case ComponentId.ListenerId l -> j.field("kind", "listener")
                    .field("declaringClass", l.declaringClass())
                    .field("method", l.method())
                    .field("eventType", l.eventType())
                    .field("priority", l.priority());
            case ComponentId.PacketId p -> j.field("kind", "packet")
                    .field("direction", p.direction())
                    .field("packetClass", p.packetClass());
            case ComponentId.TaskId t -> j.field("kind", "task")
                    .field("taskClass", t.taskClass())
                    .field("sync", t.sync());
            case ComponentId.TickPhaseId t -> j.field("kind", "tick_phase")
                    .field("phase", t.phase());
            case ComponentId.JvmStallId s -> j.field("kind", "jvm_stall")
                    .field("category", s.category())
                    .field("detail", s.detail());
        }
        long[] h = a.buckets();
        return j.field("count", a.count)
                .field("totalNanos", a.totalNanos)
                .field("maxNanos", a.maxNanos)
                .field("meanNanos", (double) a.totalNanos / a.count)
                .field("p50Nanos", LogLinearHistogram.percentile(h, 0.50, a.maxNanos))
                .field("p95Nanos", LogLinearHistogram.percentile(h, 0.95, a.maxNanos))
                .field("p99Nanos", LogLinearHistogram.percentile(h, 0.99, a.maxNanos))
                .field("inTickNanos", a.inTickNanos)
                .field("outOfTickNanos", a.outOfTickNanos)
                .field("asyncCount", a.asyncCount)
                .field("asyncNanos", a.asyncNanos)
                .field("ewmaMeanNanos", a.ewma)
                .field("ewmaDriftNanos", a.lastDrift)
                .build();
    }

    private void emit(String json) {
        sink.accept(json);
    }
}
