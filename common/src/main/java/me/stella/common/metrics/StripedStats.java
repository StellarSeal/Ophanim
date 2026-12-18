package me.stella.common.metrics;

import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

/**
 * Cumulative accumulators for samples recorded off the server thread. Writers may be any thread. The {@code prev*}
 * fields belong to the single reader and are never touched by writers.
 *
 * <p>Writers update four independent accumulators, so a concurrent read can see a sample in one of them and not yet in
 * another. Each accumulator only grows, so the skew resolves in the next delta and the sum of all deltas is exact once
 * writers are quiescent. {@code max} is reset on every read ({@link LongAccumulator#getThenReset} swaps each cell
 * atomically, so a concurrent larger value lands either in this read or in the next one, never in neither).
 */
final class StripedStats {

    final LongAdder count = new LongAdder();
    final LongAdder total = new LongAdder();
    final AtomicLongArray buckets = new AtomicLongArray(LogLinearHistogram.BUCKETS);
    final LongAccumulator max = new LongAccumulator(Math::max, 0L);

    // reader-only
    long prevCount;
    long prevTotal;
    final long[] prevBuckets = new long[LogLinearHistogram.BUCKETS];

    void record(long nanos) {
        buckets.incrementAndGet(LogLinearHistogram.index(nanos));
        total.add(nanos);
        count.increment();
        max.accumulate(nanos);
    }
}
