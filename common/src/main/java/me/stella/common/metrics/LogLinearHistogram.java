package me.stella.common.metrics;

/**
 * Static helpers over a {@code long[BUCKETS]} log-linear histogram of nanosecond durations.
 *
 * <p>Layout: index 0 is underflow (values below 2^10, including zero and negatives), indices 1..192 are
 * 24 octaves (2^10 .. 2^34) of 8 equal sub-buckets, and index 193 is overflow (2^34 and above).
 * Bucket {@code k} in 1..192 with {@code o=(k-1)/8}, {@code s=(k-1)%8} covers {@code [2^(7+o)*(8+s), 2^(7+o)*(9+s))}
 * and so has width {@code 2^(7+o)} (at least 128 ns, always even). Bounds are lower-inclusive, upper-exclusive.
 *
 * <p>Percentile rank rule (nearest rank): for {@code total} samples, {@code rank = max(1, ceil(q * total))} with
 * {@code q} clamped to [0,1]; the answer is derived from the bucket holding the rank-th smallest sample.
 * Error bound for an in-range sample (indices 1..192): the estimate is the integer midpoint
 * {@code (lower+upper)/2}, so the absolute error is at most {@code width/2} (reached at the lower bound), and the
 * relative error is at most {@code 1/(2*(8+s)) <= 1/16}. Clamping to the observed max never increases the error.
 */
public final class LogLinearHistogram {

    public static final int MIN_SHIFT = 10;
    public static final int OCTAVES = 24;
    public static final int SUB_BUCKETS = 8;
    public static final int SUB_BITS = 3;
    public static final int UNDERFLOW = 0;
    public static final int OVERFLOW = OCTAVES * SUB_BUCKETS + 1;
    public static final int BUCKETS = OVERFLOW + 1;
    public static final long MIN_VALUE = 1L << MIN_SHIFT;
    public static final long MAX_VALUE = 1L << (MIN_SHIFT + OCTAVES);

    private LogLinearHistogram() {
    }

    public static int index(long nanos) {
        if (nanos < MIN_VALUE) {
            return UNDERFLOW;
        }
        if (nanos >= MAX_VALUE) {
            return OVERFLOW;
        }
        int msb = 63 - Long.numberOfLeadingZeros(nanos);
        int sub = (int) (nanos >>> (msb - SUB_BITS)) & (SUB_BUCKETS - 1);
        return 1 + (msb - MIN_SHIFT) * SUB_BUCKETS + sub;
    }

    /** Inclusive lower bound. Underflow reports 0. */
    public static long lowerBound(int index) {
        checkIndex(index);
        if (index == UNDERFLOW) {
            return 0L;
        }
        if (index == OVERFLOW) {
            return MAX_VALUE;
        }
        int o = (index - 1) / SUB_BUCKETS;
        int s = (index - 1) % SUB_BUCKETS;
        return (long) (SUB_BUCKETS + s) << (MIN_SHIFT - SUB_BITS + o);
    }

    /** Exclusive upper bound, equal to {@code lowerBound(index + 1)}. Overflow reports {@link Long#MAX_VALUE}. */
    public static long upperBound(int index) {
        checkIndex(index);
        return index == OVERFLOW ? Long.MAX_VALUE : lowerBound(index + 1);
    }

    /** Nearest rank, see class comment. Returns 0 for an empty histogram. */
    public static long rank(long total, double q) {
        if (total <= 0) {
            return 0L;
        }
        double clamped = Double.isNaN(q) ? 1.0 : Math.min(1.0, Math.max(0.0, q));
        return Math.max(1L, (long) Math.ceil(clamped * total));
    }

    /** Percentile without a known maximum; the overflow bucket reports its lower bound. */
    public static long percentile(long[] counts, double q) {
        return percentile(counts, q, Long.MAX_VALUE);
    }

    /**
     * Midpoint estimate of the percentile, clamped to {@code observedMax}. When the selected bucket is the overflow
     * bucket the result is {@code observedMax} if it is a real maximum (at least 2^34), else the lower bound.
     * Returns 0 for an empty histogram.
     */
    public static long percentile(long[] counts, double q, long observedMax) {
        if (counts.length != BUCKETS) {
            throw new IllegalArgumentException("expected " + BUCKETS + " buckets, got " + counts.length);
        }
        long total = 0L;
        for (long c : counts) {
            total += c;
        }
        long target = rank(total, q);
        if (target == 0L) {
            return 0L;
        }
        long seen = 0L;
        int bucket = OVERFLOW;
        for (int i = 0; i < BUCKETS; i++) {
            seen += counts[i];
            if (seen >= target) {
                bucket = i;
                break;
            }
        }
        if (bucket == OVERFLOW) {
            return observedMax >= MAX_VALUE && observedMax != Long.MAX_VALUE ? observedMax : MAX_VALUE;
        }
        return Math.min((lowerBound(bucket) + upperBound(bucket)) >>> 1, observedMax);
    }

    private static void checkIndex(int index) {
        if (index < 0 || index >= BUCKETS) {
            throw new IndexOutOfBoundsException("bucket " + index);
        }
    }
}
