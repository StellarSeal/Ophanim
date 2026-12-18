package me.stella.common.metrics;

import me.stella.common.logging.session.StrictJson;
import me.stella.common.metrics.EngineTestSupport.FakeServer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MetricReaderTest {

    private static final long MS = 1_000_000L;

    private final List<String> lines = new ArrayList<>();

    private List<Map<String, Object>> records(String type) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String line : lines) {
            Map<String, Object> m = StrictJson.parseObject(line);
            if (type.equals(m.get("type"))) {
                out.add(m);
            }
        }
        return out;
    }

    private static long num(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).longValue();
    }

    private static long sum(List<Map<String, Object>> recs, String key) {
        long s = 0;
        for (Map<String, Object> r : recs) {
            s += num(r, key);
        }
        return s;
    }

    private static void tick(MetricEngine engine, int n) {
        for (int i = 0; i < n; i++) {
            engine.onTickStart();
            engine.onTickEnd(50 * MS);
        }
    }

    @Test
    void knownSamplesComeOutAsParsedJsonWithEqualTotals() throws Exception {
        MetricRegistry registry = new MetricRegistry();
        MetricSlot a = registry.register(new ComponentId.ListenerId("PlugA", "a.Listener", "onJoin", "JoinEvent", "NORMAL"));
        MetricSlot b = registry.register(new ComponentId.PacketId("in", "pkt.Move"));
        try (FakeServer server = new FakeServer()) {
            MetricEngine engine = new MetricEngine(registry, 2, server.thread);
            MetricReader reader = new MetricReader(engine, lines::add);
            long t0 = System.currentTimeMillis();
            server.run(() -> {
                engine.onTickStart();
                engine.record(a, 2 * MS);
                engine.record(a, 4 * MS);
                engine.setPhase(MetricEngine.IDLE_WAIT);
                engine.record(a, 1 * MS); // out of tick
                engine.onTickEnd(50 * MS);
                engine.onTickStart();
                engine.record(b, 3 * MS);
                engine.onTickEnd(50 * MS); // window full: flips
            });
            engine.record(a, 500_000L); // main-thread test thread = off server: striped
            engine.record(a, 700_000L);

            assertTrue(reader.poll(true));
            long t1 = System.currentTimeMillis();

            List<Map<String, Object>> metrics = records("metric");
            assertEquals(2, metrics.size());
            Map<String, Object> ma = metrics.stream().filter(m -> num(m, "slotId") == a.id()).findFirst().orElseThrow();
            assertEquals("listener", ma.get("kind"));
            assertEquals("PlugA", ma.get("plugin"));
            assertEquals("onJoin", ma.get("method"));
            assertEquals(5L, num(ma, "count"));
            assertEquals(2 * MS + 4 * MS + 1 * MS + 500_000L + 700_000L, num(ma, "totalNanos"));
            assertEquals(6 * MS, num(ma, "inTickNanos"));
            assertEquals(1 * MS, num(ma, "outOfTickNanos"));
            assertEquals(2L, num(ma, "asyncCount"));
            assertEquals(1_200_000L, num(ma, "asyncNanos"));
            assertEquals(num(ma, "totalNanos"), num(ma, "inTickNanos") + num(ma, "outOfTickNanos") + num(ma, "asyncNanos"));
            assertEquals(4 * MS, num(ma, "maxNanos"));
            assertTrue(num(ma, "p50Nanos") > 0 && num(ma, "p50Nanos") <= num(ma, "p95Nanos")
                    && num(ma, "p95Nanos") <= num(ma, "p99Nanos") && num(ma, "p99Nanos") <= 4 * MS);
            assertTrue(num(ma, "intervalStartMillis") >= t0 - 1 && num(ma, "intervalEndMillis") <= t1 + 1);
            assertTrue(num(ma, "intervalStartMillis") <= num(ma, "intervalEndMillis"));
            Map<String, Object> mb = metrics.stream().filter(m -> num(m, "slotId") == b.id()).findFirst().orElseThrow();
            assertEquals("packet", mb.get("kind"));
            assertEquals("in", mb.get("direction"));
            assertEquals(3 * MS, num(mb, "inTickNanos"));

            Map<String, Object> engineRec = records("engine").get(0);
            assertEquals(false, engineRec.get("final"));
            assertEquals(2L, num(engineRec, "slotsReported"));
            assertEquals(0L, num(engineRec, "slotsCut"));
            assertEquals(2L, num(engineRec, "ticks"));
            assertEquals(100 * MS, num(engineRec, "tickNanos"));
            assertEquals(1, records("plugin_rollup").stream().filter(r -> "PlugA".equals(r.get("plugin"))).count());

            // the next interval holds only what happened after: values are per interval, not cumulative
            lines.clear();
            engine.record(a, MS);
            reader.poll(true);
            List<Map<String, Object>> second = records("metric");
            assertEquals(1, second.size());
            assertEquals(1L, num(second.get(0), "count"));
            assertEquals(MS, num(second.get(0), "totalNanos"));
            assertTrue(num(second.get(0), "intervalStartMillis") >= num(ma, "intervalEndMillis"));
        }
    }

    @Test
    void finalReportIsExactWithStripedSamplesAndAnUnackedWindow() throws Exception {
        MetricRegistry registry = new MetricRegistry();
        MetricSlot s = registry.register(EngineTestSupport.task(1));
        MetricSlot async = registry.register(EngineTestSupport.task(2), true);
        long expectedCount = 0;
        long expectedTotal = 0;
        try (FakeServer server = new FakeServer()) {
            MetricEngine engine = new MetricEngine(registry, 2, server.thread);
            MetricReader reader = new MetricReader(engine, lines::add);
            // window 1 published and never acked (reader never polled), window 2 skipped, partial window active
            for (int w = 0; w < 3; w++) {
                server.run(() -> {
                    engine.onTickStart();
                    engine.record(s, MS);
                    engine.record(s, 3 * MS);
                    engine.onTickEnd(MS);
                    engine.onHeartbeat();
                });
                expectedCount += 2;
                expectedTotal += 4 * MS;
            }
            assertTrue(engine.skippedSwaps() > 0, "the reader was never polled, so a swap must have been skipped");
            server.run(() -> engine.record(s, 5 * MS)); // unpublished partial window
            expectedCount++;
            expectedTotal += 5 * MS;
            Thread[] threads = new Thread[4];
            for (int i = 0; i < threads.length; i++) {
                threads[i] = new Thread(() -> {
                    for (int n = 0; n < 1000; n++) {
                        engine.record(async, 2_000L);
                        engine.record(s, 1_000L);
                    }
                });
                threads[i].start();
            }
            for (Thread t : threads) {
                t.join();
            }
            long asyncCount = 4000;
            expectedCount += 4000; // striped part of slot s
            expectedTotal += 4000 * 1_000L;

            server.run(engine::flushOnStop);
            assertTrue(reader.finish());

            List<Map<String, Object>> metrics = records("metric");
            Map<String, Object> ms = metrics.stream().filter(m -> num(m, "slotId") == s.id()).findFirst().orElseThrow();
            Map<String, Object> mAsync = metrics.stream().filter(m -> num(m, "slotId") == async.id()).findFirst().orElseThrow();
            assertEquals(expectedCount, num(ms, "count"));
            assertEquals(expectedTotal, num(ms, "totalNanos"));
            assertEquals(4000L, num(ms, "asyncCount"));
            assertEquals(asyncCount, num(mAsync, "count"));
            assertEquals(asyncCount * 2_000L, num(mAsync, "totalNanos"));
            assertEquals(0L, num(mAsync, "inTickNanos"));
            Map<String, Object> engineRec = records("engine").get(0);
            assertEquals(true, engineRec.get("final"));
            assertTrue(num(engineRec, "skippedSwapAttemptsTotal") > 0);
            assertTrue(reader.finish(), "finish is idempotent");
            assertEquals(1, records("engine").size(), "no second final report");
            assertFalse(reader.poll(true), "a finished reader does nothing");
        }
    }

    @Test
    void rollupsCountEverySlotEvenPastTheTopLimit() throws Exception {
        MetricRegistry registry = new MetricRegistry();
        List<MetricSlot> slots = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            slots.add(registry.register(new ComponentId.TaskId(i % 2 == 0 ? "even" : "odd", "T" + i, false)));
        }
        try (FakeServer server = new FakeServer()) {
            MetricEngine engine = new MetricEngine(registry, 1, server.thread);
            MetricReader reader = new MetricReader(engine, lines::add, 5);
            long total = 0;
            long count = 0;
            for (int i = 0; i < slots.size(); i++) {
                MetricSlot slot = slots.get(i);
                long nanos = (i + 1) * MS;
                int reps = i + 1;
                server.run(() -> {
                    engine.onTickStart();
                    for (int r = 0; r < reps; r++) {
                        engine.record(slot, nanos);
                    }
                });
                total += nanos * reps;
                count += reps;
            }
            server.run(() -> engine.onTickEnd(MS));
            reader.poll(true);

            List<Map<String, Object>> metrics = records("metric");
            assertEquals(5, metrics.size());
            // top 5 by in-tick time are the slots with the largest (i+1)^2: 12, 11, 10, 9, 8
            assertEquals(12L * 12 * MS, num(metrics.get(0), "inTickNanos"));
            for (int i = 1; i < metrics.size(); i++) {
                assertTrue(num(metrics.get(i - 1), "inTickNanos") >= num(metrics.get(i), "inTickNanos"));
            }
            List<Map<String, Object>> rollups = records("plugin_rollup");
            assertEquals(2, rollups.size());
            assertEquals(count, sum(rollups, "count"));
            assertEquals(total, sum(rollups, "totalNanos"));
            assertEquals(total, sum(rollups, "inTickNanos"));
            assertEquals(12L, sum(rollups, "slots"));
            Map<String, Object> engineRec = records("engine").get(0);
            assertEquals(5L, num(engineRec, "slotsReported"));
            assertEquals(7L, num(engineRec, "slotsCut"));
            assertEquals(5L, num(engineRec, "topN"));
        }
    }

    @Test
    void emptyIntervalWritesOnlyTheEngineSelfReport() {
        MetricRegistry registry = new MetricRegistry();
        registry.register(EngineTestSupport.task(1));
        MetricEngine engine = new MetricEngine(registry, 1, Thread.currentThread());
        MetricReader reader = new MetricReader(engine, lines::add);
        reader.poll(true);
        assertEquals(1, lines.size());
        assertEquals("engine", StrictJson.parseObject(lines.get(0)).get("type"));
    }

    @Test
    void ewmaFollowsWindowMeansAndReportsDrift() throws Exception {
        MetricRegistry registry = new MetricRegistry();
        MetricSlot s = registry.register(EngineTestSupport.task(1));
        try (FakeServer server = new FakeServer()) {
            MetricEngine engine = new MetricEngine(registry, 1, server.thread);
            MetricReader reader = new MetricReader(engine, lines::add);
            long[] means = {10 * MS, 20 * MS};
            for (long mean : means) {
                server.run(() -> {
                    engine.onTickStart();
                    engine.record(s, mean);
                    engine.onTickEnd(MS);
                });
                reader.poll(false); // one window per poll
            }
            reader.poll(true);
            Map<String, Object> m = records("metric").get(0);
            double ewma = 10 * MS + 0.2 * (20 * MS - 10 * MS);
            assertEquals(ewma, ((Number) m.get("ewmaMeanNanos")).doubleValue(), 1.0);
            assertEquals(10 * MS, ((Number) m.get("ewmaDriftNanos")).doubleValue(), 1.0);
        }
    }

    @Test
    void tombstonedSlotsAreReportedOnceMoreThenReleased() throws Exception {
        MetricRegistry registry = new MetricRegistry();
        MetricSlot s = registry.register(new ComponentId.TaskId("gone", "T", false));
        try (FakeServer server = new FakeServer()) {
            MetricEngine engine = new MetricEngine(registry, 1, server.thread);
            MetricReader reader = new MetricReader(engine, lines::add);
            server.run(() -> {
                engine.onTickStart();
                engine.record(s, MS);
                engine.onTickEnd(MS);
            });
            registry.tombstonePlugin("gone");
            reader.poll(true);
            assertEquals(1, records("metric").size());
            for (int i = 0; i < 3; i++) {
                server.run(() -> tick(engine, 1));
                reader.poll(true);
            }
            assertNull(registry.get(s.id()), "the reader releases retired slots");
        }
    }
}
