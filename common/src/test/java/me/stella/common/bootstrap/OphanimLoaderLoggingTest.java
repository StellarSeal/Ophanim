package me.stella.common.bootstrap;

import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.PlatformProvider;
import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.TaskDispatcher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;

import static org.junit.jupiter.api.Assertions.*;

class OphanimLoaderLoggingTest {

    @TempDir
    Path dir;

    private static final class Capture extends Handler {
        final List<String> messages = new CopyOnWriteArrayList<>();

        @Override
        public void publish(LogRecord record) {
            messages.add(record.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    private class Provider implements PlatformProvider {
        final Capture capture = new Capture();

        @Override
        public OphanimPlatform create() {
            return new OphanimPlatform(ServerPlatform.BUKKIT, "test", dir);
        }

        @Override
        public TaskDispatcher dispatcher() {
            return new TaskDispatcher() {
                @Override
                public CompletableFuture<Void> runTaskSync(Runnable task) {
                    task.run();
                    return CompletableFuture.completedFuture(null);
                }

                @Override
                public <T> CompletableFuture<T> callMethodSync(Callable<T> task) {
                    try {
                        return CompletableFuture.completedFuture(task.call());
                    } catch (Exception e) {
                        return CompletableFuture.failedFuture(e);
                    }
                }
            };
        }

        @Override
        public Handler logHandler() {
            return capture;
        }
    }

    @AfterEach
    void cleanup() {
        OphanimLoader.shutdown();
    }

    @Test
    void buildRoutesLogsToPlatformHandlerAndSurvivesShutdownRebuild() throws Exception {
        Provider first = new Provider();
        OphanimLoader.build(first);
        assertTrue(first.capture.messages.stream().anyMatch(m -> m.contains("Ophanim runtime started")),
                first.capture.messages.toString());
        OphanimLoader.shutdown();

        Provider second = new Provider();
        OphanimLoader.build(second);
        assertTrue(second.capture.messages.stream().anyMatch(m -> m.contains("Ophanim runtime started")),
                second.capture.messages.toString());
        assertTrue(second.capture.messages.stream().anyMatch(m -> m.contains("Session log manager started")));
    }

    @Test
    void unwritableDataDirectoryDoesNotStopTheRuntime() throws Exception {
        Path blocker = Files.writeString(dir.resolve("file"), "x");
        Provider provider = new Provider() {
            @Override
            public OphanimPlatform create() {
                return new OphanimPlatform(ServerPlatform.BUKKIT, "test", blocker);
            }
        };
        OphanimLoader.build(provider);
        assertEquals(OphanimRuntime.State.STARTED, OphanimRuntime.SELF.get().state());
        assertTrue(provider.capture.messages.stream().anyMatch(m -> m.contains("Session logging disabled")));
        assertFalse(me.stella.common.logging.session.SessionLogManager.SELF.isSet());
    }
}
