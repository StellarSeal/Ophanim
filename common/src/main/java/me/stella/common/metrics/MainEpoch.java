package me.stella.common.metrics;

import java.util.Arrays;

/**
 * One server-thread accumulation buffer. All fields are plain: the server thread writes the active epoch, the reader
 * touches only the retired one, and {@link MetricEngine} orders the hand-over (see its class comment).
 */
final class MainEpoch {

    long count;
    long totalNanos;
    long maxNanos;
    long inTickNanos;
    long outOfTickNanos;
    final long[] buckets = new long[LogLinearHistogram.BUCKETS];

    void reset() {
        count = 0L;
        totalNanos = 0L;
        maxNanos = 0L;
        inTickNanos = 0L;
        outOfTickNanos = 0L;
        Arrays.fill(buckets, 0L);
    }
}
