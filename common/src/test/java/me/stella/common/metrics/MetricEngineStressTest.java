package me.stella.common.metrics;

import me.stella.common.metrics.EngineTestSupport.Acc;
import me.stella.common.metrics.EngineTestSupport.Aggregate;
import me.stella.common.metrics.EngineTestSupport.FakeServer;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static me.stella.common.metrics.EngineTestSupport.task;
import static org.junit.jupiter.api.Assertions.*;

/** Concurrency tests. Duration of the long ones comes from -Dophanim.stress.seconds (default 2). */
class MetricEngineStressTest {

    private static double stressSeconds() {
        String v = System.getProperty("ophanim.stress.seconds");
        if (v == null || v.isBlank() || v.startsWith("${")) {
            return 2.0;
        }
        return Double.parseDouble(v.trim());
    }

    private static long randomNanos(SplittableRandom rnd) {
        int kind = rnd.nextInt(100);
        if (kind == 0) {
            return -rnd.nextLong(1, 1_000_000);              // negative: counted as 0
        }
        if (kind == 1) {
            return rnd.nextLong(1L << 34, 1L << 40);         // overflow bucket
        }
        return 1L << rnd.nextInt(8, 34) | rnd.nextLong(1L << 8); // spread over octaves
    }

    @Test
    void swapAckContentionLosesNothingAndIsExact() throws Exception {
        final int slotCount = 6;
        MetricRegistry reg = new MetricRegistry();
        MetricSlot[] slots = new MetricSlot[slotCount];
        for (int i = 0; i < slotCount; i++) {
            slots[i] = reg.register(task(i));
        }
        final AtomicReference<MetricEngine> holder = new AtomicReference<>();
        final Acc[] expected = new Acc[slotCount];
        for (int i = 0; i < slotCount; i++) {
            expected[i] = new Acc();
        }
        final AtomicBoolean done = new AtomicBoolean();
        final AtomicLong records = new AtomicLong();
        final long deadline = System.nanoTime() + (long) (stressSeconds() * 1e9);

        Thread writer = new Thread(() -> {
            MetricEngine engine = holder.get();
            SplittableRandom rnd = new SplittableRandom(1);
            long n = 0;
            while (System.nanoTime() < deadline) {
                if (rnd.nextInt(8) == 0) {              // between ticks
                    engine.setPhase(rnd.nextBoolean() ? MetricEngine.PRE_TICK_DRAIN : MetricEngine.IDLE_WAIT);
                    for (int k = rnd.nextInt(3); k > 0; k--) {
                        n += rec(engine, slots, expected, rnd, false);
                    }
                }
                engine.onTickStart();
                for (int k = 1 + rnd.nextInt(30); k > 0; k--) {
                    n += rec(engine, slots, expected, rnd, true);
                }
                engine.onTickEnd(rnd.nextLong(50_000_000));
            }
            records.set(n);
            engine.flushOnStop();
            done.set(true);
        }, "stress-server");
        MetricEngine engine = new MetricEngine(reg, 3, writer);
        holder.set(engine);

        Aggregate agg = new Aggregate();
        writer.start();
        SplittableRandom delay = new SplittableRandom(2);
        long drained = 0;
        while (!done.get()) {
            if (engine.drainWindow(agg) != 0) {
                drained++;
            }
            int r = delay.nextInt(100);
            if (r < 10) {
                LockSupport.parkNanos(delay.nextLong(2_000_000));
            } else if (r < 11) {
                LockSupport.parkNanos(delay.nextLong(25_000_000));
            } else if (r < 60) {
                Thread.onSpinWait();
            }
        }
        writer.join(10_000);
        assertFalse(writer.isAlive());
        assertTrue(engine.drainAfterStop(agg));

        long totalCount = 0;
        for (int i = 0; i < slotCount; i++) {
            Acc got = agg.bySlot.getOrDefault(slots[i].id(), new Acc());
            Acc want = expected[i];
            assertEquals(want.count, got.count, "count slot " + i);
            assertEquals(want.total, got.total, "total slot " + i);
            assertEquals(want.max, got.max, "max slot " + i);
            assertEquals(want.inTick, got.inTick, "inTick slot " + i);
            assertEquals(want.outOfTick, got.outOfTick, "outOfTick slot " + i);
            assertArrayEquals(want.buckets, got.buckets, "buckets slot " + i);
            totalCount += got.count;
        }
        assertEquals(records.get(), totalCount);
        assertTrue(drained > 0);
        System.out.println("[stress] seconds=" + stressSeconds() + " recordsWritten=" + records.get()
                + " windowsDrained=" + (drained + 1) + " skippedSwaps=" + engine.skippedSwaps()
                + " ticksSeen=" + agg.windowTicks);
    }

    private static int rec(MetricEngine engine, MetricSlot[] slots, Acc[] expected, SplittableRandom rnd,
                           boolean inTick) {
        int i = rnd.nextInt(slots.length);
        long v = randomNanos(rnd);
        engine.record(slots[i], v);
        long c = Math.max(v, 0);
        Acc e = expected[i];
        e.count++;
        e.total += c;
        e.max = Math.max(e.max, c);
        if (inTick) {
            e.inTick += c;
        } else {
            e.outOfTick += c;
        }
        e.buckets[LogLinearHistogram.index(c)]++;
        return 1;
    }

    @Test
    void stripedPathWithConcurrentReaderAndServerThreadIsExact() throws Exception {
        MetricRegistry reg = new MetricRegistry();
        MetricSlot shared = reg.register(task(1));          // lazy striped allocation raced by every thread
        MetricSlot pre = reg.register(task(2), true);
        try (FakeServer server = new FakeServer()) {
            MetricEngine engine = new MetricEngine(reg, 2, server.thread);
            final int threads = 16;
            final int per = 150_000;
            CyclicBarrier start = new CyclicBarrier(threads + 1);
            long[][] sums = new long[threads][2];
            long[] maxes = new long[threads];
            List<Thread> ts = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int id = t;
                Thread th = new Thread(() -> {
                    try {
                        start.await();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                    SplittableRandom rnd = new SplittableRandom(100 + id);
                    for (int i = 0; i < per; i++) {
                        long v = 1L << rnd.nextInt(8, 36) | rnd.nextLong(1L << 8);
                        engine.record(shared, v);
                        engine.record(pre, v);
                        sums[id][0] += v;
                        sums[id][1]++;
                        maxes[id] = Math.max(maxes[id], v);
                    }
                }, "striped-" + t);
                ts.add(th);
                th.start();
            }
            Aggregate agg = new Aggregate();
            AtomicBoolean writersDone = new AtomicBoolean();
            AtomicLong serverCount = new AtomicLong();
            long[] serverTotal = new long[1];
            // the server thread records into the same slots concurrently, through the plain path
            Thread serverLoop = new Thread(() -> server.run(() -> {
                SplittableRandom rnd = new SplittableRandom(7);
                while (!writersDone.get()) {
                    engine.onTickStart();
                    long v = 1L << rnd.nextInt(8, 30);
                    engine.record(shared, v);
                    serverTotal[0] += v;
                    serverCount.incrementAndGet();
                    engine.onTickEnd(1);
                }
                engine.flushOnStop();
            }));
            serverLoop.start();
            start.await();
            for (Thread t : ts) {
                Thread joiner = t;
                while (joiner.isAlive()) {
                    engine.drainStriped(agg);
                    engine.drainWindow(agg);
                    joiner.join(1);
                }
            }
            writersDone.set(true);
            serverLoop.join(10_000);
            assertFalse(serverLoop.isAlive());
            engine.drainStriped(agg);
            assertTrue(engine.drainAfterStop(agg));
            engine.drainStriped(agg);

            long total = 0;
            long count = 0;
            long max = 0;
            for (int t = 0; t < threads; t++) {
                total += sums[t][0];
                count += sums[t][1];
                max = Math.max(max, maxes[t]);
            }
            Acc p = agg.bySlot.get(pre.id());
            assertEquals(count, p.count);
            assertEquals(total, p.total);
            assertEquals(max, p.max);
            assertEquals(count, p.bucketSum());
            Acc s = agg.bySlot.get(shared.id());
            assertEquals(count + serverCount.get(), s.count);
            assertEquals(total + serverTotal[0], s.total);
            assertEquals(count + serverCount.get(), s.bucketSum());
            assertEquals(max, s.max);
        }
    }

    @Test
    void serverPathAllocatesNothingAfterWarmup() throws Exception {
        com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeAllocationSupport(bean);
        MetricRegistry reg = new MetricRegistry();
        MetricSlot[] slots = new MetricSlot[4];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = reg.register(task(i));
        }
        try (FakeServer server = new FakeServer()) {
            MetricEngine engine = new MetricEngine(reg, 20, server.thread);
            AtomicBoolean stop = new AtomicBoolean();
            Aggregate agg = new Aggregate();
            Thread reader = new Thread(() -> {
                while (!stop.get()) {
                    engine.drainWindow(agg);
                    LockSupport.parkNanos(200_000);
                }
            }, "alloc-reader");
            reader.start();
            long[] measured = new long[2];
            server.run(() -> {
                long tid = Thread.currentThread().threadId();
                runLoad(engine, slots, 300_000);          // warm-up: JIT, class init, ledger, first flips
                bean.getThreadAllocatedBytes(tid);
                long probe0 = bean.getThreadAllocatedBytes(tid);
                long probe1 = bean.getThreadAllocatedBytes(tid);
                long before = bean.getThreadAllocatedBytes(tid);
                runLoad(engine, slots, 1_000_000);
                long after = bean.getThreadAllocatedBytes(tid);
                measured[0] = after - before;
                measured[1] = probe1 - probe0;
            });
            stop.set(true);
            reader.join(5_000);
            System.out.println("[alloc] bytes over 1M server-path records = " + measured[0]
                    + " (measurement probe overhead " + measured[1] + ")");
            assertEquals(0L, measured[0]);
            assertTrue(engine.skippedSwaps() >= 0);
        }
    }

    private static void assumeAllocationSupport(com.sun.management.ThreadMXBean bean) {
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported());
        bean.setThreadAllocatedMemoryEnabled(true);
    }

    private static void runLoad(MetricEngine engine, MetricSlot[] slots, int records) {
        long v = 1_500;
        int n = 0;
        while (n < records) {
            engine.onTickStart();
            for (int k = 0; k < 50 && n < records; k++, n++) {
                v = (v * 31 + 17) & 0xFFFFFFFL;
                engine.record(slots[n & 3], v - 100);       // includes negatives
            }
            engine.onTickEnd(v);
        }
    }

    @Test
    void ledgerCopiesAreNeverTornUnderOverwrite() throws Exception {
        MetricRegistry reg = new MetricRegistry();
        MetricSlot[] slots = new MetricSlot[5];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = reg.register(task(i));
        }
        final AtomicReference<MetricEngine> holder = new AtomicReference<>();
        final AtomicBoolean done = new AtomicBoolean();
        final long deadline = System.nanoTime() + (long) (Math.max(1.0, stressSeconds() / 2) * 1e9);
        Thread writer = new Thread(() -> {
            MetricEngine engine = holder.get();
            SplittableRandom rnd = new SplittableRandom(3);
            long tick = 0;
            while (System.nanoTime() < deadline) {
                tick++;
                int touched = 1 + rnd.nextInt(5);
                for (int k = 0; k < 40; k++) {
                    if (k == 10) {
                        engine.onTickStart();                  // the first 10 samples precede the tick
                    }
                    engine.record(slots[k % touched], tick);   // every sample of tick t is worth exactly t
                }
                engine.onTickEnd(tick * 7);
            }
            engine.flushOnStop();
            done.set(true);
        }, "ledger-server");
        MetricEngine engine = new MetricEngine(reg, 1_000_000, writer);
        holder.set(engine);
        writer.start();
        long accepted = 0;
        long discarded = 0;
        long[] out = new long[MetricEngine.ledgerCopyLength()];
        while (!done.get()) {
            long latest = engine.latestLedgerTick();
            for (long t = Math.max(1, latest - 63); t <= latest; t++) {      // oldest first: the likeliest to be torn
                int n = engine.copyLedgerTick(t, out);
                if (n < 0) {
                    discarded++;
                    continue;
                }
                accepted++;
                assertEquals(t * 7, out[0], "tick header of " + t);
                long samples = 0;
                long inTick = 0;
                for (int e = 0; e < n; e++) {
                    long count = out[2 + e * 4 + 3];
                    assertTrue(count >= 1);
                    inTick += out[2 + e * 4 + 1];
                    assertEquals(t * count, out[2 + e * 4 + 1] + out[2 + e * 4 + 2], "torn entry in tick " + t);
                    samples += count;
                }
                assertEquals(t * 30, inTick, "in-tick time of " + t);
                assertEquals(40, samples, "entries of tick " + t + " must sum to its samples");
            }
        }
        writer.join(10_000);
        assertTrue(accepted > 0);
        System.out.println("[ledger] accepted=" + accepted + " discarded=" + discarded);
    }
}
