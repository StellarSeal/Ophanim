package me.stella.common.metrics;

import me.stella.common.bootstrap.OphanimRuntime;
import me.stella.common.logging.session.StrictJson;
import me.stella.common.metrics.EngineTestSupport.FakeServer;
import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.TaskDispatcher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class MetricsServiceTest {

    private static final long MS = 1_000_000L;

    @TempDir
    Path dataDir;

    /** Runs sync tasks on the fake server thread, or parks them while {@code hold} is set. */
    private static final class ServerDispatcher extends TaskDispatcher {
        final FakeServer server;
        volatile boolean hold;
        final List<Runnable> parked = new CopyOnWriteArrayList<>();

        ServerDispatcher(FakeServer server) {
            this.server = server;
        }

        @Override
        public CompletableFuture<Void> runTaskSync(Runnable task) {
            if (hold) {
                parked.add(task);
                return new CompletableFuture<>();
            }
            return server.submit(task);
        }

        @Override
        public <T> CompletableFuture<T> callMethodSync(Callable<T> task) {
            throw new UnsupportedOperationException();
        }
    }

    @AfterEach
    void cleanup() {
        OphanimRuntime.SELF.clear();
        TaskDispatcher.SELF.clear();
        MetricsService.SELF.clear();
    }

    private OphanimRuntime runtime(ServerPlatform platform, TaskDispatcher dispatcher, MetricsService metrics) {
        return new OphanimRuntime(new OphanimPlatform(platform, "test", dataDir), dispatcher,
                Logger.getLogger("metrics-service-test"), metrics);
    }

    private List<Map<String, Object>> diagnostics() throws Exception {
        Path sessions = dataDir.resolve("sessions");
        List<Map<String, Object>> out = new ArrayList<>();
        try (var dirs = Files.list(sessions)) {
            Path session = dirs.findFirst().orElseThrow();
            for (String line : Files.readAllLines(session.resolve("diagnostics.jsonl"))) {
                out.add(StrictJson.parseObject(line));
            }
        }
        return out;
    }

    private static List<Map<String, Object>> ofType(List<Map<String, Object>> all, String type) {
        return all.stream().filter(m -> type.equals(m.get("type"))).toList();
    }

    private static long sum(List<Map<String, Object>> recs, String key) {
        return recs.stream().mapToLong(r -> ((Number) r.get(key)).longValue()).sum();
    }

    private static void awaitTrue(java.util.function.BooleanSupplier cond) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!cond.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "condition not reached");
            Thread.sleep(5);
        }
    }

    @Test
    void runtimeWritesPeriodicAndFinalReportsWithExactTotals() throws Exception {
        try (FakeServer server = new FakeServer()) {
            ServerDispatcher dispatcher = new ServerDispatcher(server);
            MetricsService metrics = new MetricsService(10, 60, 5, 2, 200);
            OphanimRuntime runtime = runtime(ServerPlatform.BUKKIT, dispatcher, metrics);
            server.run(runtime::start); // the start thread is the server thread
            assertTrue(metrics.hasServerThread());
            MetricSlot slot = metrics.registry().register(new ComponentId.ListenerId("P", "p.L", "on", "E", "NORMAL"), true);
            MetricEngine engine = metrics.engine();

            long expectedCount = 0;
            long expectedTotal = 0;
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(400);
            while (System.nanoTime() < deadline) {
                server.run(() -> {
                    engine.record(slot, 2 * MS);
                    engine.record(slot, 3 * MS);
                });
                engine.record(slot, MS); // off the server thread
                expectedCount += 3;
                expectedTotal += 6 * MS;
                Thread.sleep(7);
            }
            runtime.stop(); // from the test thread: the flush goes through the dispatcher
            assertFalse(MetricsService.SELF.isSet());

            List<Map<String, Object>> all = diagnostics();
            List<Map<String, Object>> metricRecs = ofType(all, "metric");
            assertEquals(expectedCount, sum(metricRecs, "count"));
            assertEquals(expectedTotal, sum(metricRecs, "totalNanos"));
            assertEquals(expectedTotal, sum(metricRecs, "inTickNanos") + sum(metricRecs, "outOfTickNanos")
                    + sum(metricRecs, "asyncNanos"));
            assertEquals(expectedCount, sum(ofType(all, "plugin_rollup"), "count"));
            List<Map<String, Object>> engines = ofType(all, "engine");
            assertTrue(engines.size() >= 2, "periodic reports plus the final one: " + engines.size());
            assertEquals(true, engines.get(engines.size() - 1).get("final"));
            assertEquals(1, engines.stream().filter(e -> Boolean.TRUE.equals(e.get("final"))).count());
            long previousEnd = 0;
            for (Map<String, Object> e : engines) {
                long start = ((Number) e.get("intervalStartMillis")).longValue();
                long end = ((Number) e.get("intervalEndMillis")).longValue();
                assertTrue(start <= end && start >= previousEnd);
                previousEnd = end;
            }
        }
    }

    @Test
    void heartbeatRunAfterStopDoesNotTouchTheEngine() throws Exception {
        try (FakeServer server = new FakeServer()) {
            ServerDispatcher dispatcher = new ServerDispatcher(server);
            MetricsService metrics = new MetricsService(10_000, 60_000, 5, 20, 200);
            OphanimRuntime runtime = runtime(ServerPlatform.BUKKIT, dispatcher, metrics);
            server.run(runtime::start);
            MetricEngine engine = metrics.engine();
            awaitTrue(() -> engine.latestLedgerTick() > 0); // heartbeats drive the ledger
            dispatcher.hold = true;
            awaitTrue(() -> !dispatcher.parked.isEmpty());
            server.run(() -> { }); // let an already running heartbeat finish
            long before = engine.latestLedgerTick();

            server.run(runtime::stop); // direct flush on the server thread
            for (Runnable parked : dispatcher.parked) {
                server.run(parked);
            }
            assertEquals(before, engine.latestLedgerTick());
            assertEquals(OphanimRuntime.State.STOPPED, runtime.state());
        }
    }

    @Test
    void runtimeWithoutServerThreadRecordsStripedOnly() throws Exception {
        TaskDispatcher dispatcher = new TaskDispatcher() {
            @Override
            public CompletableFuture<Void> runTaskSync(Runnable task) {
                throw new AssertionError("no sync work expected without a server thread");
            }

            @Override
            public <T> CompletableFuture<T> callMethodSync(Callable<T> task) {
                throw new AssertionError();
            }
        };
        MetricsService metrics = new MetricsService(10, 50, 5, 2, 200);
        OphanimRuntime runtime = runtime(ServerPlatform.VELOCITY, dispatcher, metrics);
        runtime.start(); // this thread would be the server thread on Paper; on Velocity it must not be
        assertFalse(metrics.hasServerThread());
        MetricSlot slot = metrics.registry().register(new ComponentId.TaskId("v", "T", false));
        MetricEngine engine = metrics.engine();
        engine.record(slot, 2 * MS); // the start thread: still striped
        Thread t = new Thread(() -> {
            for (int i = 0; i < 100; i++) {
                engine.record(slot, MS);
            }
        });
        t.start();
        t.join();
        Thread.sleep(60);
        runtime.stop();

        List<Map<String, Object>> recs = ofType(diagnostics(), "metric");
        assertEquals(101L, sum(recs, "count"));
        assertEquals(102 * MS, sum(recs, "totalNanos"));
        assertEquals(101L, sum(recs, "asyncCount"));
        assertEquals(0L, sum(recs, "inTickNanos"));
        assertEquals(0L, sum(recs, "outOfTickNanos"));
        assertEquals(0L, engine.latestLedgerTick(), "no heartbeat on Velocity");
    }
}
