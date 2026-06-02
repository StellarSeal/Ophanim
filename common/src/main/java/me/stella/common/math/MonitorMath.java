package me.stella.common.math;

import org.openjdk.jol.info.GraphLayout;

import java.util.Collection;

public final class MonitorMath {

    private static final double EPSILON = 1.0E-9D;

    private MonitorMath() {
    }

    public static long estimatePacketBytes(Object packetHandle) {
        try {
            return GraphLayout.parseInstance(packetHandle).totalSize();
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static double mean(Collection<? extends Number> values) {
        if (values == null || values.isEmpty()) {
            return 0.0D;
        }

        double total = 0.0D;
        for (Number value : values) {
            total += value.doubleValue();
        }
        return total / values.size();
    }

    public static double standardDeviation(Collection<? extends Number> values, double mean) {
        if (values == null || values.size() < 2) {
            return 0.0D;
        }

        double sumSquares = 0.0D;
        for (Number value : values) {
            double delta = value.doubleValue() - mean;
            sumSquares += delta * delta;
        }
        return Math.sqrt(sumSquares / (values.size() - 1));
    }

    public static double zScore(long value, double mean, double stddev) {
        return zScore((double) value, mean, stddev);
    }

    public static double zScore(double value, double mean, double stddev) {
        if (stddev <= EPSILON) {
            if (mean <= 0.0D) {
                return value > 0.0D ? Double.POSITIVE_INFINITY : 0.0D;
            }
            return value > mean ? Double.POSITIVE_INFINITY : 0.0D;
        }
        return (value - mean) / stddev;
    }

    public static boolean isOutlier(double value, double mean, double stddev, double minRatio, double minZScore) {
        if (value <= 0.0D || mean <= 0.0D) {
            return false;
        }

        return (value / mean) >= minRatio && zScore(value, mean, stddev) >= minZScore;
    }
}
