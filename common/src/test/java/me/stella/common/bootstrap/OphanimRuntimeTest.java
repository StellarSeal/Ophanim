package me.stella.common.bootstrap;

import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.TaskDispatcher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class OphanimRuntimeTest {

    private static final class FakeDispatcher extends TaskDispatcher {
        final AtomicInteger closes = new AtomicInteger();

        @Override
        public CompletableFuture<Void> runTaskSync(Runnable task) {
            task.run();
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public <T> CompletableFuture<T> callMethodSync(Callable<T> task) {
            try {
                return CompletableFuture.completedFuture(task.call());
            } catch (Exception exception) {
                return CompletableFuture.failedFuture(exception);
            }
        }

        @Override
        public void close() {
            closes.incrementAndGet();
            super.close();
        }
    }

    @TempDir
    static Path dataDir;

    private static OphanimPlatform platform() {
        return new OphanimPlatform(ServerPlatform.BUKKIT, "test", dataDir);
    }

    private static OphanimRuntime runtime(FakeDispatcher dispatcher) {
        return new OphanimRuntime(platform(), dispatcher, Logger.getLogger("ophanim-runtime-test"));
    }

    @AfterEach
    void cleanup() {
        OphanimRuntime.SELF.clear();
        TaskDispatcher.SELF.clear();
    }

    @Test
    void startAndStopAreIdempotentAndTransitionState() {
        FakeDispatcher dispatcher = new FakeDispatcher();
        OphanimRuntime runtime = runtime(dispatcher);
        assertEquals(OphanimRuntime.State.NEW, runtime.state());

        runtime.start();
        runtime.start();
        assertEquals(OphanimRuntime.State.STARTED, runtime.state());
        assertSame(runtime, OphanimRuntime.SELF.get());
        assertSame(dispatcher, TaskDispatcher.SELF.get());
        assertNotNull(runtime.capabilities());
        assertSame(dispatcher.scheduler(), runtime.scheduler());
        assertEquals(dataDir, runtime.dataDirectory());

        runtime.stop();
        runtime.stop();
        assertEquals(OphanimRuntime.State.STOPPED, runtime.state());
        assertEquals(1, dispatcher.closes.get());
        assertFalse(TaskDispatcher.SELF.isSet());
        assertFalse(OphanimRuntime.SELF.isSet());

        runtime.start();
        assertEquals(OphanimRuntime.State.STOPPED, runtime.state(), "a stopped runtime cannot restart");
    }

    @Test
    void secondRuntimeStartsAfterFirstStops() {
        FakeDispatcher first = new FakeDispatcher();
        OphanimRuntime one = runtime(first);
        one.start();
        one.stop();

        FakeDispatcher second = new FakeDispatcher();
        OphanimRuntime two = runtime(second);
        two.start();
        assertSame(two, OphanimRuntime.SELF.get());
        assertSame(second, TaskDispatcher.SELF.get());
        two.stop();
        assertEquals(1, second.closes.get());
        assertFalse(OphanimRuntime.SELF.isSet());
    }

    @Test
    void staleStopDoesNotClearNewerRuntime() {
        OphanimRuntime one = runtime(new FakeDispatcher());
        one.start();
        FakeDispatcher secondDispatcher = new FakeDispatcher();
        OphanimRuntime two = runtime(secondDispatcher);
        two.start();
        one.stop();
        assertSame(two, OphanimRuntime.SELF.get());
        assertSame(secondDispatcher, TaskDispatcher.SELF.get());
        two.stop();
    }

    @Test
    void stopWithoutStartClosesDispatcher() {
        FakeDispatcher dispatcher = new FakeDispatcher();
        OphanimRuntime runtime = runtime(dispatcher);
        runtime.stop();
        assertEquals(1, dispatcher.closes.get());
        assertEquals(OphanimRuntime.State.STOPPED, runtime.state());
    }

    @Test
    void drainingTaskCanReadStateWhileStopping() throws Exception {
        OphanimRuntime runtime = runtime(new FakeDispatcher());
        runtime.start();
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<OphanimRuntime.State> observed = new AtomicReference<>();
        runtime.scheduler().virtual(() -> {
            started.countDown();
            while (runtime.state() != OphanimRuntime.State.STOPPED && !Thread.currentThread().isInterrupted()) {
                Thread.onSpinWait();
            }
            if (!Thread.currentThread().isInterrupted()) {
                observed.set(runtime.state());
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        runtime.stop();
        assertEquals(OphanimRuntime.State.STOPPED, observed.get());
    }

    @Test
    void noShutdownHooksInMainSources() throws Exception {
        Path root = Path.of("src", "main", "java");
        List<String> offenders = new ArrayList<>();
        try (var files = java.nio.file.Files.walk(root)) {
            for (Path file : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                if (java.nio.file.Files.readString(file).contains("addShutdownHook")) {
                    offenders.add(file.toString());
                }
            }
        }
        assertTrue(offenders.isEmpty(), "shutdown hooks found: " + offenders);
    }
}
