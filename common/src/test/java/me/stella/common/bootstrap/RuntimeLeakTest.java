package me.stella.common.bootstrap;

import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.PlatformProvider;
import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.TaskDispatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.logging.ConsoleHandler;
import java.util.logging.Handler;

import static org.junit.jupiter.api.Assertions.*;

/** A stopped runtime must leave nothing that keeps the plugin classloader or its threads alive. */
class RuntimeLeakTest {

    @Test
    void stoppedRuntimeReleasesItsClassLoaderAndThreads(@TempDir Path dataDirectory) throws Exception {
        WeakReference<ClassLoader> loader = cycleInIsolatedLoader(dataDirectory);
        try (var sessions = Files.list(dataDirectory.resolve("sessions"))) {
            assertEquals(1, sessions.count(), "the isolated runtime must really have run");
        }

        long deadline = System.nanoTime() + 15_000_000_000L;
        while (loader.get() != null && System.nanoTime() < deadline) {
            System.gc();
            Thread.sleep(50);
        }
        assertNull(loader.get(), "classloader is still reachable after stop");
    }

    private static WeakReference<ClassLoader> cycleInIsolatedLoader(Path dataDirectory) throws Exception {
        URL[] urls = {
                Path.of("target", "classes").toUri().toURL(),
                Path.of("target", "test-classes").toUri().toURL()
        };
        // Parent without the application classpath, so every Ophanim class is loaded by this loader.
        URLClassLoader loader = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader());
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try {
            Class<?> cycle = loader.loadClass(Cycle.class.getName());
            assertSame(loader, cycle.getClassLoader());
            cycle.getMethod("run", Path.class).invoke(null, dataDirectory);
        } finally {
            thread.setContextClassLoader(previous);
            loader.close();
        }
        List<String> leaked = Thread.getAllStackTraces().keySet().stream()
                .filter(candidate -> candidate.isAlive() && candidate.getContextClassLoader() == loader)
                .map(Thread::getName)
                .toList();
        assertEquals(List.of(), leaked, "threads outlived the runtime");
        return new WeakReference<>(loader);
    }

    /** Runs inside the isolated loader. */
    public static final class Cycle {

        public static void run(Path dataDirectory) throws Exception {
            OphanimLoader.build(new Provider(dataDirectory));
            if (OphanimRuntime.SELF.get().state() != OphanimRuntime.State.STARTED) {
                throw new IllegalStateException("runtime did not start");
            }
            OphanimRuntime.SELF.get().scheduler().virtual(() -> { }).status().get();
            OphanimLoader.shutdown();
        }
    }

    private record Provider(Path dataDirectory) implements PlatformProvider {

        @Override
        public OphanimPlatform create() {
            return new OphanimPlatform(ServerPlatform.BUKKIT, "leak-test", dataDirectory);
        }

        @Override
        public TaskDispatcher dispatcher() {
            return new InlineDispatcher();
        }

        @Override
        public Handler logHandler() {
            return new ConsoleHandler();
        }
    }

    private static final class InlineDispatcher extends TaskDispatcher {

        @Override
        public CompletableFuture<Void> runTaskSync(Runnable task) {
            task.run();
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public <T> CompletableFuture<T> callMethodSync(Callable<T> task) {
            throw new UnsupportedOperationException();
        }
    }
}
