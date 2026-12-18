package me.stella.common.metrics;

import me.stella.common.metrics.EngineTestSupport.Acc;
import me.stella.common.metrics.EngineTestSupport.Aggregate;
import me.stella.common.metrics.EngineTestSupport.FakeServer;
import me.stella.common.scheduler.TaskDispatcher;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static me.stella.common.metrics.EngineTestSupport.task;
import static org.junit.jupiter.api.Assertions.*;

class MetricEngineTest {

    @Test
    void phaseTaggingIsExactAndNegativesCountAsZero() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot s = reg.register(task(1));
            MetricEngine engine = new MetricEngine(reg, 1, server.thread);
            server.run(() -> {
                engine.record(s, 5_000);                 // IDLE_WAIT
                engine.setPhase(MetricEngine.PRE_TICK_DRAIN);
                engine.record(s, 7_000);                 // out of tick
                engine.onTickStart();
                engine.record(s, 11_000);
                engine.record(s, -42);                   // in tick, counted as 0
                engine.record(s, Long.MIN_VALUE);
                engine.record(s, Long.MAX_VALUE / 4);    // overflow bucket
                engine.onTickEnd(100);                   // flips (N=1)
                engine.record(s, 13_000);                // belongs to the next window
            });
            Aggregate agg = new Aggregate();
            assertEquals(1, engine.drainWindow(agg));
            Acc a = agg.bySlot.get(s.id());
            assertEquals(6, a.count);
            assertEquals(5_000 + 7_000 + 11_000 + Long.MAX_VALUE / 4, a.total);
            assertEquals(11_000 + Long.MAX_VALUE / 4, a.inTick);
            assertEquals(12_000, a.outOfTick);
            assertEquals(Long.MAX_VALUE / 4, a.max);
            assertEquals(6, a.bucketSum());
            assertEquals(1, a.buckets[LogLinearHistogram.index(5_000)]);
            assertEquals(2, a.buckets[LogLinearHistogram.UNDERFLOW]);
            assertEquals(1, a.buckets[LogLinearHistogram.OVERFLOW]);
            assertEquals(1, agg.windowTicks);
            assertEquals(100, agg.windowTickNanos);
            assertEquals(0, engine.drainWindow(agg), "nothing new");
        }
    }

    @Test
    void windowFlipsOnlyAfterNTicksAndLeavesNextWindowIntact() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot s = reg.register(task(1));
            MetricEngine engine = new MetricEngine(reg, 3, server.thread);
            server.run(() -> {
                for (int i = 0; i < 2; i++) {
                    engine.onTickStart();
                    engine.record(s, 1_000);
                    engine.onTickEnd(10);
                }
            });
            Aggregate agg = new Aggregate();
            assertEquals(0, engine.drainWindow(agg));
            server.run(() -> {
                engine.onTickStart();
                engine.record(s, 1_000);
                engine.onTickEnd(10);
                engine.record(s, 2_000);
            });
            assertEquals(1, engine.drainWindow(agg));
            assertEquals(3, agg.bySlot.get(s.id()).count);
            assertEquals(3, agg.windowTicks);
            assertEquals(0, engine.skippedSwaps());
            server.run(engine::flushOnStop);
            assertTrue(engine.drainAfterStop(agg));
            assertEquals(4, agg.bySlot.get(s.id()).count);
            assertEquals(5_000, agg.bySlot.get(s.id()).total);
        }
    }

    @Test
    void lateReaderSkipsFlipAndLosesNothing() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot s = reg.register(task(1));
            MetricEngine engine = new MetricEngine(reg, 1, server.thread);
            long[] written = new long[2];
            server.run(() -> {
                for (int i = 1; i <= 10; i++) {
                    engine.onTickStart();
                    engine.record(s, i * 1_000L);
                    written[0]++;
                    written[1] += i * 1_000L;
                    engine.onTickEnd(1); // flip at tick 1; reader never acks, so ticks 2..10 skip
                }
            });
            assertEquals(9, engine.skippedSwaps());
            Aggregate agg = new Aggregate();
            assertEquals(1, engine.drainWindow(agg));
            assertEquals(1, agg.bySlot.get(s.id()).count, "first window holds only tick 1");
            server.run(() -> {
                engine.onTickStart();
                engine.onTickEnd(1); // acked now: flips with the extended window
            });
            assertEquals(2, engine.drainWindow(agg));
            Acc a = agg.bySlot.get(s.id());
            assertEquals(written[0], a.count);
            assertEquals(written[1], a.total);
            assertEquals(11, agg.windowTicks, "ticks of both windows: 1 + 10");
        }
    }

    @Test
    void slotRegisteredMidWindowIsExact() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot a = reg.register(task(1));
            MetricEngine engine = new MetricEngine(reg, 1, server.thread);
            Aggregate agg = new Aggregate();
            server.run(() -> {
                engine.onTickStart();
                engine.record(a, 100);
                engine.onTickEnd(1);
            });
            MetricSlot late = reg.register(task(2)); // registered while window 1 is published but not drained
            server.run(() -> engine.record(late, 500));
            assertEquals(1, engine.drainWindow(agg));
            assertNull(agg.bySlot.get(late.id()));
            server.run(() -> {
                engine.onTickStart();
                engine.record(late, 700);
                engine.onTickEnd(1);
            });
            assertEquals(2, engine.drainWindow(agg));
            assertEquals(2, agg.bySlot.get(late.id()).count);
            assertEquals(1_200, agg.bySlot.get(late.id()).total);
        }
    }

    @Test
    void stopAfterAckPublishesPartialWindow() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot s = reg.register(task(1));
            MetricEngine engine = new MetricEngine(reg, 5, server.thread);
            Aggregate agg = new Aggregate();
            server.run(() -> {
                engine.record(s, 3_000);
                engine.flushOnStop();
            });
            assertTrue(engine.drainAfterStop(agg));
            assertEquals(1, agg.bySlot.get(s.id()).count);
            assertEquals(1, agg.windows);
            assertEquals(1, agg.lastSeq);
            assertTrue(engine.drainAfterStop(agg), "idempotent");
            assertEquals(1, agg.windows);
        }
    }

    @Test
    void stopWithUnackedWindowLosesNothing() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot s = reg.register(task(1));
            MetricEngine engine = new MetricEngine(reg, 1, server.thread);
            Aggregate agg = new Aggregate();
            server.run(() -> {
                engine.onTickStart();
                engine.record(s, 1_000);
                engine.onTickEnd(1);          // published, never acked
                engine.record(s, 2_000);      // partial window in the other epoch
                engine.record(s, 4_000);
            });
            assertFalse(engine.drainAfterStop(agg), "server has not stopped");
            assertTrue(agg.bySlot.isEmpty());
            server.run(engine::flushOnStop);  // cannot flip: unacked
            assertTrue(engine.drainAfterStop(agg));
            Acc a = agg.bySlot.get(s.id());
            assertEquals(3, a.count);
            assertEquals(7_000, a.total);
            assertEquals(3, a.bucketSum());
            assertEquals(0, engine.drainWindow(agg));
        }
    }

    @Test
    void throwingSinkStillZeroesAndAcks() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot a = reg.register(task(1));
            MetricSlot b = reg.register(task(2));
            MetricEngine engine = new MetricEngine(reg, 1, server.thread);
            server.run(() -> {
                engine.onTickStart();
                engine.record(a, 1_000);
                engine.record(b, 1_000);
                engine.onTickEnd(1);
            });
            MetricEngine.WindowSink bad = (slot, c, t, m, i, o, bk) -> {
                throw new IllegalStateException("boom");
            };
            assertThrows(IllegalStateException.class, () -> engine.drainWindow(bad));
            server.run(() -> {
                engine.onTickStart();
                engine.onTickEnd(1);
            });
            Aggregate agg = new Aggregate();
            assertEquals(2, engine.drainWindow(agg));
            assertTrue(agg.bySlot.isEmpty(), "first window was consumed, nothing resurfaces");
        }
    }

    @Test
    void stripedLazyAllocationIsSingleAndExactUnder16Threads() throws Exception {
        MetricRegistry reg = new MetricRegistry();
        MetricSlot lazy = reg.register(task(1));
        MetricSlot eager = reg.register(task(2), true);
        assertFalse(lazy.hasStripedPath());
        assertTrue(eager.hasStripedPath());
        try (FakeServer server = new FakeServer()) {
            MetricEngine engine = new MetricEngine(reg, 1, server.thread);
            int threads = 16;
            int per = 20_000;
            CyclicBarrier barrier = new CyclicBarrier(threads);
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            List<Future<long[]>> fs = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int seed = t;
                fs.add(pool.submit((Callable<long[]>) () -> {
                    barrier.await();
                    long sum = 0;
                    for (int i = 0; i < per; i++) {
                        long v = 1_000L + (i * 7919L + seed * 104729L) % 5_000_000L;
                        engine.record(lazy, v);
                        engine.record(eager, v);
                        sum += v;
                    }
                    return new long[]{sum};
                }));
            }
            Aggregate agg = new Aggregate();
            long expected = 0;
            for (Future<long[]> f : fs) {
                expected += f.get()[0];
            }
            pool.shutdown();
            assertTrue(lazy.hasStripedPath());
            engine.drainStriped(agg);
            for (MetricSlot s : new MetricSlot[]{lazy, eager}) {
                Acc a = agg.bySlot.get(s.id());
                assertEquals((long) threads * per, a.count);
                assertEquals(expected, a.total);
                assertEquals((long) threads * per, a.bucketSum());
            }
            assertEquals(0, engine.drainStriped(new Aggregate()), "no growth, no report");
        }
    }

    @Test
    void stripedMaxResetsPerRead() throws Exception {
        MetricRegistry reg = new MetricRegistry();
        MetricSlot s = reg.register(task(1), true);
        try (FakeServer server = new FakeServer()) {
            MetricEngine engine = new MetricEngine(reg, 1, server.thread);
            engine.record(s, 9_000);
            engine.record(s, -5);
            long[] seenMax = new long[2];
            engine.drainStriped((slot, c, t, m, b) -> seenMax[0] = m);
            engine.record(s, 3_000);
            engine.drainStriped((slot, c, t, m, b) -> seenMax[1] = m);
            assertEquals(9_000, seenMax[0]);
            assertEquals(3_000, seenMax[1]);
        }
    }

    @Test
    void ledgerRecordsPerTickEntriesAndDetectsOverwrite() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot a = reg.register(task(1));
            MetricSlot b = reg.register(task(2));
            MetricEngine engine = new MetricEngine(reg, 1000, server.thread);
            server.run(() -> {
                engine.setPhase(MetricEngine.PRE_TICK_DRAIN);
                engine.record(a, 7);             // before the tick starts: belongs to the tick it delays
                engine.onTickStart();
                engine.record(a, 100);
                engine.record(b, 50);
                engine.record(a, 25);
                engine.onTickEnd(777);
            });
            long[] out = new long[MetricEngine.ledgerCopyLength()];
            long tick = engine.latestLedgerTick();
            assertEquals(1, tick);
            assertEquals(2, engine.copyLedgerTick(tick, out));
            assertEquals(777, out[0]);
            assertEquals(0, out[1]);
            assertArrayEquals(new long[]{a.id(), 125, 7, 3, b.id(), 50, 0, 1}, java.util.Arrays.copyOfRange(out, 2, 10));
            assertEquals(-1, engine.copyLedgerTick(2, out), "not published yet");
            server.run(() -> {
                for (int i = 0; i < 64; i++) {
                    engine.onTickStart();
                    engine.onTickEnd(1);
                }
            });
            assertEquals(-1, engine.copyLedgerTick(1, out), "overwritten");
            assertEquals(0, engine.copyLedgerTick(engine.latestLedgerTick(), out));
        }
    }

    @Test
    void heartbeatClosesTheLedgerWindow() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot a = reg.register(task(1));
            MetricEngine engine = new MetricEngine(reg, 1000, server.thread);
            server.run(() -> {
                engine.record(a, 5);
                engine.onHeartbeat();
                engine.record(a, 9);
                engine.onHeartbeat();
            });
            long[] out = new long[MetricEngine.ledgerCopyLength()];
            assertEquals(2, engine.latestLedgerTick());
            assertEquals(1, engine.copyLedgerTick(1, out));
            assertArrayEquals(new long[]{0, 0, a.id(), 0, 5, 1}, java.util.Arrays.copyOf(out, 6));
            assertEquals(1, engine.copyLedgerTick(2, out));
            assertArrayEquals(new long[]{0, 0, a.id(), 0, 9, 1}, java.util.Arrays.copyOf(out, 6));
        }
    }

    @Test
    void ledgerTruncatesAfter256EntriesAndCountsIt() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot[] slots = new MetricSlot[300];
            for (int i = 0; i < slots.length; i++) {
                slots[i] = reg.register(task(i));
            }
            MetricEngine engine = new MetricEngine(reg, 1000, server.thread);
            server.run(() -> {
                engine.onTickStart();
                for (MetricSlot s : slots) {
                    engine.record(s, 10);
                }
                engine.record(slots[299], 10);   // repeat of a dropped slot must not corrupt anything
                engine.record(slots[0], 10);
                engine.onTickEnd(1);
            });
            long[] out = new long[MetricEngine.ledgerCopyLength()];
            assertEquals(256, engine.copyLedgerTick(1, out));
            assertEquals(44, out[1]);
            assertEquals(44, engine.ledgerTruncations());
            assertEquals(20, out[2 + 1]);
            assertEquals(2, out[2 + 3]);
            assertEquals(slots[255].id(), out[2 + 255 * 4]);
        }
    }

    @Test
    void releaseAfterTombstoneIsDeferredUntilFollowingWindowAndSafeForLateWriters() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot dead = reg.register(new ComponentId.TaskId("gone", "X", false), true);
            MetricSlot live = reg.register(task(1));
            MetricEngine engine = new MetricEngine(reg, 1, server.thread);
            Aggregate agg = new Aggregate();
            server.run(() -> {
                engine.onTickStart();
                engine.record(dead, 1_000);
                engine.record(live, 1_000);
                engine.onTickEnd(1);
            });
            engine.record(dead, 4_000); // striped
            assertEquals(1, reg.tombstonePlugin("gone"));
            assertThrows(IllegalStateException.class, () -> reg.release(live));
            assertEquals(1, engine.drainWindow(agg));      // tombstone observed during window 1
            engine.drainStriped(agg);
            assertEquals(0, engine.releaseRetired(), "window 2 not drained yet");
            assertSame(dead, reg.get(dead.id()));
            server.run(() -> {
                engine.record(dead, 2_000);                 // late write into the next window
                engine.onTickStart();
                engine.onTickEnd(1);
            });
            assertEquals(2, engine.drainWindow(agg));
            assertEquals(3, agg.bySlot.get(dead.id()).count, "two main samples and one striped");
            assertEquals(7_000, agg.bySlot.get(dead.id()).total);
            engine.record(dead, 8_000);                     // striped sample not yet reported
            assertEquals(0, engine.releaseRetired(), "pending striped delta blocks the release");
            engine.drainStriped(agg);
            assertEquals(1, engine.releaseRetired());
            assertNull(reg.get(dead.id()));
            assertSame(live, reg.get(live.id()));
            assertFalse(reg.release(dead), "already released");
            // a late writer holding the released handle: server path and striped path, no exception, no effect
            server.run(() -> engine.record(dead, 5_000));
            engine.record(dead, 6_000);
            long before = agg.bySlot.get(dead.id()).total;
            server.run(() -> {
                engine.onTickStart();
                engine.record(live, 1);
                engine.onTickEnd(1);
            });
            assertEquals(3, engine.drainWindow(agg));
            engine.drainStriped(agg);
            assertEquals(before, agg.bySlot.get(dead.id()).total);
            assertEquals(15_000, before, "main 1000+2000, striped 4000+8000; nothing from the late writer");
            assertEquals(4, agg.bySlot.get(dead.id()).count);
            assertEquals(1_001, agg.bySlot.get(live.id()).total);
        }
    }

    @Test
    void heartbeatSubmitsAtMostOneTaskAndFlipsOnServerThread() throws Exception {
        try (FakeServer server = new FakeServer()) {
            MetricRegistry reg = new MetricRegistry();
            MetricSlot s = reg.register(task(1));
            MetricEngine engine = new MetricEngine(reg, 2, server.thread);
            List<Runnable> queue = new ArrayList<>();
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            TaskDispatcher dispatcher = new TaskDispatcher() {
                @Override
                public CompletableFuture<Void> runTaskSync(Runnable task) {
                    queue.add(task);
                    CompletableFuture<Void> f = new CompletableFuture<>();
                    futures.add(f);
                    return f;
                }

                @Override
                public <T> CompletableFuture<T> callMethodSync(Callable<T> task) {
                    throw new UnsupportedOperationException();
                }
            };
            try {
                AtomicBoolean tickSource = new AtomicBoolean(true);
                HeartbeatTask hb = new HeartbeatTask(engine, dispatcher, tickSource::get);
                hb.run();
                assertTrue(queue.isEmpty(), "tick source active: nothing submitted");
                tickSource.set(false);
                hb.run();
                hb.run();
                hb.run();
                assertEquals(1, queue.size());
                assertTrue(hb.isOutstanding());
                server.run(() -> {
                    engine.record(s, 1_000);
                    queue.get(0).run();
                });
                futures.get(0).complete(null);
                assertFalse(hb.isOutstanding());
                hb.run();
                assertEquals(2, queue.size());
                server.run(() -> queue.get(1).run());      // second beat completes the window of 2
                futures.get(1).completeExceptionally(new RuntimeException("x"));
                assertFalse(hb.isOutstanding(), "failure frees the slot too");
                Aggregate agg = new Aggregate();
                assertEquals(1, engine.drainWindow(agg));
                assertEquals(1, agg.bySlot.get(s.id()).count);
                assertEquals(2, agg.windowTicks);
            } finally {
                dispatcher.close();
            }
        }
    }
}
