package me.stella.common.metrics;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;
import java.util.function.LongSupplier;

import static me.stella.common.metrics.LogLinearHistogram.*;
import static org.junit.jupiter.api.Assertions.*;

class LogLinearHistogramTest {

    @Test
    void layoutConstants() {
        assertEquals(194, BUCKETS);
        assertEquals(193, OVERFLOW);
        assertEquals(1L << 34, MAX_VALUE);
    }

    @Test
    void everyBucketBoundaryMapsToItsBucket() {
        for (int i = 0; i < BUCKETS; i++) {
            long lo = lowerBound(i);
            assertEquals(i, index(lo), "lower bound of " + i);
            if (i > 0) {
                assertEquals(i - 1, index(lo - 1), "value below lower bound of " + i);
            }
            if (i < OVERFLOW) {
                assertEquals(i, index(upperBound(i) - 1), "last value of " + i);
            }
        }
        assertEquals(OVERFLOW, index(Long.MAX_VALUE));
    }

    @Test
    void boundsAreContinuousAndWidthMatchesFormula() {
        for (int i = 0; i < OVERFLOW; i++) {
            assertEquals(upperBound(i), lowerBound(i + 1), "continuity at " + i);
        }
        assertEquals(MIN_VALUE, upperBound(UNDERFLOW));
        assertEquals(MAX_VALUE, lowerBound(OVERFLOW));
        for (int i = 1; i <= 192; i++) {
            assertEquals(1L << (7 + (i - 1) / 8), upperBound(i) - lowerBound(i));
        }
    }

    @Test
    void zeroAndNegativeGoToUnderflow() {
        assertEquals(UNDERFLOW, index(0));
        assertEquals(UNDERFLOW, index(-5));
        assertEquals(UNDERFLOW, index(Long.MIN_VALUE));
        assertEquals(UNDERFLOW, index(1023));
        assertEquals(1, index(1024));
    }

    @Test
    void rankRule() {
        assertEquals(0, rank(0, 0.5));
        assertEquals(1, rank(10, 0.0));
        assertEquals(1, rank(10, -3));
        assertEquals(5, rank(10, 0.5));
        assertEquals(10, rank(10, 1.0));
        assertEquals(10, rank(10, 7));
        assertEquals(3, rank(10, 0.21));
    }

    @Test
    void emptyHistogramReturnsZero() {
        assertEquals(0, percentile(new long[BUCKETS], 0.5));
    }

    @Test
    void rejectsWrongLength() {
        assertThrows(IllegalArgumentException.class, () -> percentile(new long[10], 0.5));
    }

    @Test
    void clampsToObservedMax() {
        long[] c = new long[BUCKETS];
        c[index(1030)]++;
        assertEquals(1030, percentile(c, 1.0, 1030));
        assertEquals(1088, percentile(c, 1.0));
    }

    @Test
    void overflowBucketReportsMaxOrLowerBound() {
        long[] c = new long[BUCKETS];
        c[OVERFLOW]++;
        assertEquals(MAX_VALUE, percentile(c, 0.5));
        assertEquals(1L << 40, percentile(c, 0.5, 1L << 40));
    }

    @Test
    void errorBoundsUniform() {
        Random r = new Random(1L);
        checkAgainstExact(() -> 1024 + (long) (r.nextDouble() * 5_000_000), 200_000);
    }

    @Test
    void errorBoundsLogNormal() {
        Random r = new Random(2L);
        checkAgainstExact(() -> clampRange((long) Math.exp(12 + 3 * r.nextGaussian())), 200_000);
    }

    @Test
    void errorBoundsBimodal() {
        Random r = new Random(3L);
        checkAgainstExact(() -> r.nextInt(10) < 7
                ? 20_000 + r.nextInt(30_000)
                : clampRange((long) Math.exp(19 + r.nextGaussian())), 200_000);
    }

    private static long clampRange(long v) {
        return Math.max(MIN_VALUE, Math.min(MAX_VALUE - 1, v));
    }

    /** Samples are in range, so the absolute error must not exceed half the width of the exact value's bucket. */
    private static void checkAgainstExact(LongSupplier gen, int n) {
        long[] samples = new long[n];
        long[] counts = new long[BUCKETS];
        long max = 0;
        for (int i = 0; i < n; i++) {
            long v = gen.getAsLong();
            samples[i] = v;
            counts[index(v)]++;
            max = Math.max(max, v);
        }
        Arrays.sort(samples);
        for (double q : new double[]{0.0, 0.01, 0.1, 0.25, 0.5, 0.75, 0.9, 0.95, 0.99, 0.999, 1.0}) {
            long exact = samples[(int) rank(n, q) - 1];
            int b = index(exact);
            long halfWidth = (upperBound(b) - lowerBound(b)) / 2;
            long estimate = percentile(counts, q, max);
            assertTrue(Math.abs(estimate - exact) <= halfWidth,
                    "q=" + q + " exact=" + exact + " estimate=" + estimate + " halfWidth=" + halfWidth);
            assertTrue(Math.abs(estimate - exact) * 16 <= exact, "relative 1/16 at q=" + q);
        }
    }
}
