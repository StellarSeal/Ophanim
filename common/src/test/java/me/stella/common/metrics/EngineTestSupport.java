package me.stella.common.metrics;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

final class EngineTestSupport {

    private EngineTestSupport() {
    }

    /** A single thread that stands in for the server thread; work is submitted to it and awaited. */
    static final class FakeServer implements AutoCloseable {
        private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "fake-server");
            t.setDaemon(true);
            return t;
        });
        final Thread thread;

        FakeServer() {
            try {
                thread = exec.submit(Thread::currentThread).get();
            } catch (InterruptedException | ExecutionException e) {
                throw new IllegalStateException(e);
            }
        }

        java.util.concurrent.CompletableFuture<Void> submit(Runnable r) {
            return java.util.concurrent.CompletableFuture.runAsync(r, exec);
        }

        void run(Runnable r) {
            try {
                exec.submit(r).get(30, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof RuntimeException re) {
                    throw re;
                }
                if (e.getCause() instanceof Error err) {
                    throw err;
                }
                throw new IllegalStateException(e.getCause());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public void close() {
            exec.shutdownNow();
        }
    }

    /** Per-slot totals; adds both main windows and striped deltas. Used from the single reader thread. */
    static final class Acc {
        long count;
        long total;
        long max;
        long inTick;
        long outOfTick;
        final long[] buckets = new long[LogLinearHistogram.BUCKETS];

        long bucketSum() {
            long s = 0;
            for (long b : buckets) {
                s += b;
            }
            return s;
        }
    }

    static final class Aggregate implements MetricEngine.WindowSink, MetricEngine.StripedSink {
        final Map<Integer, Acc> bySlot = new TreeMap<>();
        long windows;
        long windowTicks;
        long windowTickNanos;
        long lastSeq;

        Acc acc(int id) {
            return bySlot.computeIfAbsent(id, k -> new Acc());
        }

        @Override
        public void windowStart(long seq, int ticks, long tickNanos) {
            windows++;
            windowTicks += ticks;
            windowTickNanos += tickNanos;
            lastSeq = seq;
        }

        @Override
        public void slot(MetricSlot slot, long count, long totalNanos, long maxNanos, long inTickNanos,
                         long outOfTickNanos, long[] buckets) {
            Acc a = acc(slot.id());
            a.count += count;
            a.total += totalNanos;
            a.max = Math.max(a.max, maxNanos);
            a.inTick += inTickNanos;
            a.outOfTick += outOfTickNanos;
            for (int i = 0; i < buckets.length; i++) {
                a.buckets[i] += buckets[i];
            }
        }

        @Override
        public void delta(MetricSlot slot, long count, long totalNanos, long maxNanos, long[] bucketDeltas) {
            Acc a = acc(slot.id());
            a.count += count;
            a.total += totalNanos;
            a.max = Math.max(a.max, maxNanos);
            for (int i = 0; i < bucketDeltas.length; i++) {
                a.buckets[i] += bucketDeltas[i];
            }
        }
    }

    static ComponentId.TaskId task(int n) {
        return new ComponentId.TaskId("p", "T" + n, false);
    }
}
