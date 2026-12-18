package me.stella.common.metrics;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class MetricRegistryTest {

    private static ComponentId.TaskId task(String plugin, int n) {
        return new ComponentId.TaskId(plugin, "T" + n, false);
    }

    @Test
    void registerIsIdempotentAndIdsAreDense() {
        MetricRegistry r = new MetricRegistry();
        assertEquals(1, r.size());
        MetricSlot a = r.register(task("p", 1));
        MetricSlot b = r.register(task("p", 2));
        assertSame(a, r.register(task("p", 1)));
        assertEquals(1, a.id());
        assertEquals(2, b.id());
        assertSame(b, r.get(2));
        assertNull(r.get(3));
        assertNull(r.get(-1));
        assertFalse(a.isOverflow());
        assertSame(a, r.lookup(task("p", 1)));
        assertEquals(0, r.globalOverflowSlot().id());
        assertSame(r.globalOverflowSlot(), r.get(0));
    }

    @Test
    void idempotentUnder32Threads() throws Exception {
        MetricRegistry r = new MetricRegistry();
        int components = 500;
        ExecutorService pool = Executors.newFixedThreadPool(32);
        CyclicBarrier barrier = new CyclicBarrier(32);
        List<Future<MetricSlot[]>> futures = new ArrayList<>();
        for (int t = 0; t < 32; t++) {
            final int offset = t;
            futures.add(pool.submit(() -> {
                barrier.await();
                MetricSlot[] out = new MetricSlot[components];
                for (int i = 0; i < components; i++) {
                    int k = (i + offset * 7) % components;
                    out[k] = r.register(task("p", k));
                    assertSame(out[k], r.get(out[k].id()));
                }
                return out;
            }));
        }
        MetricSlot[] first = futures.get(0).get();
        for (Future<MetricSlot[]> f : futures) {
            MetricSlot[] got = f.get();
            for (int i = 0; i < components; i++) {
                assertSame(first[i], got[i]);
            }
        }
        pool.shutdown();
        assertEquals(components + 1, r.size());
        Set<Integer> ids = new HashSet<>();
        for (MetricSlot s : first) {
            assertTrue(ids.add(s.id()));
        }
        for (int i = 0; i < r.size(); i++) {
            assertNotNull(r.get(i));
        }
    }

    @Test
    void tombstonedComponentGetsNewSlotWithNewId() {
        MetricRegistry r = new MetricRegistry();
        MetricSlot old = r.register(task("p", 1));
        MetricSlot other = r.register(task("q", 1));
        assertEquals(1, r.tombstonePlugin("p"));
        assertTrue(old.isTombstoned());
        assertFalse(other.isTombstoned());
        assertNull(r.lookup(task("p", 1)));
        assertSame(old, r.get(old.id()));
        MetricSlot fresh = r.register(task("p", 1));
        assertNotSame(old, fresh);
        assertTrue(fresh.id() > other.id());
        assertFalse(fresh.isTombstoned());
        assertEquals(0, r.tombstonePlugin("unknown"));
        assertEquals(1, r.tombstonePlugin("p"));
        assertEquals(0, r.tombstonePlugin("p"));
    }

    @Test
    void capCountsLiveSlotsSoTombstoningFreesCapacity() {
        MetricRegistry r = new MetricRegistry(3);
        for (int i = 0; i < 3; i++) {
            assertFalse(r.register(task("p", i)).isOverflow());
        }
        assertTrue(r.register(task("p", 3)).isOverflow());
        assertEquals(1, r.overflowRegistrations());
        r.tombstonePlugin("p");
        assertFalse(r.register(task("p", 3)).isOverflow());
    }

    @Test
    void pastCapSharesPerPluginOverflowSlotAndCounts() {
        MetricRegistry r = new MetricRegistry(2, 10);
        r.register(task("p", 0));
        r.register(task("q", 0));
        MetricSlot o1 = r.register(task("p", 1));
        MetricSlot o2 = r.register(task("p", 2));
        MetricSlot oq = r.register(task("q", 1));
        assertTrue(o1.isOverflow());
        assertSame(o1, o2);
        assertNotSame(o1, oq);
        assertEquals(3, r.overflowRegistrations());
        assertSame(o1, r.register(task("p", 1)));
        assertEquals(4, r.overflowRegistrations());
        assertNull(r.lookup(task("p", 1)));
    }

    @Test
    void overflowSlotsAreBoundedThenGlobalSlotIsUsed() {
        MetricRegistry r = new MetricRegistry(0, 2);
        MetricSlot a = r.register(task("a", 0));
        MetricSlot b = r.register(task("b", 0));
        MetricSlot c = r.register(task("c", 0));
        MetricSlot d = r.register(task("d", 0));
        assertNotSame(a, b);
        assertSame(r.globalOverflowSlot(), c);
        assertSame(r.globalOverflowSlot(), d);
        assertEquals(4, r.overflowRegistrations());
        assertEquals(3, r.size());
        r.tombstonePlugin("a");
        MetricSlot e = r.register(task("e", 0));
        assertTrue(e.isOverflow());
        assertNotSame(r.globalOverflowSlot(), e);
        assertTrue(e.id() > b.id());
    }

    @Test
    void componentsWithoutPluginOverflowToGlobalSlot() {
        MetricRegistry r = new MetricRegistry(1);
        r.register(new ComponentId.TickPhaseId("a"));
        MetricSlot s = r.register(new ComponentId.TickPhaseId("b"));
        assertSame(r.globalOverflowSlot(), s);
        assertEquals(0, r.tombstonePlugin(""), "plugin-less components are never tombstoned");
    }

    @Test
    void overflowSlotIsTombstonedWithItsPlugin() {
        MetricRegistry r = new MetricRegistry(0, 4);
        MetricSlot o = r.register(task("p", 0));
        assertEquals(1, r.tombstonePlugin("p"));
        assertTrue(o.isTombstoned());
        MetricSlot again = r.register(task("p", 0));
        assertNotSame(o, again);
        assertTrue(again.isOverflow());
    }

    @Test
    void tableGrowthKeepsEarlierSlotsReadable() {
        MetricRegistry r = new MetricRegistry();
        for (int i = 0; i < 1000; i++) {
            MetricSlot s = r.register(task("p", i));
            assertSame(s, r.get(s.id()));
        }
        for (int i = 1; i <= 1000; i++) {
            assertEquals(task("p", i - 1), r.get(i).component());
        }
    }

    @Test
    void concurrentRegisterAndTombstoneKeepsInvariants() throws Exception {
        MetricRegistry r = new MetricRegistry(50, 4);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        List<Future<?>> fs = new ArrayList<>();
        for (int t = 0; t < 16; t++) {
            final int seed = t;
            fs.add(pool.submit(() -> {
                for (int i = 0; i < 2000; i++) {
                    if (seed % 4 == 0 && i % 50 == 0) {
                        r.tombstonePlugin("p" + (i % 3));
                    } else {
                        MetricSlot s = r.register(task("p" + (i % 3), i % 80));
                        assertSame(s, r.get(s.id()));
                    }
                }
            }));
        }
        for (Future<?> f : fs) {
            f.get();
        }
        pool.shutdown();
        int liveNormal = 0;
        for (int i = 0; i < r.size(); i++) {
            MetricSlot s = r.get(i);
            assertNotNull(s);
            assertEquals(i, s.id());
            if (!s.isOverflow() && !s.isTombstoned()) {
                liveNormal++;
            }
        }
        assertTrue(liveNormal <= 50);
    }
}
