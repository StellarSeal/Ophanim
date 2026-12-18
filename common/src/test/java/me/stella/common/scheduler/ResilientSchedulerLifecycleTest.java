package me.stella.common.scheduler;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ResilientSchedulerLifecycleTest {

    @Test
    void fixedRateTasksNeverOverlapAndSkippedRunsAreCounted() throws Exception {
        ResilientScheduler scheduler = new ResilientScheduler(4);
        AtomicInteger concurrent = new AtomicInteger();
        AtomicInteger maxConcurrent = new AtomicInteger();
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch enough = new CountDownLatch(2);
        try {
            scheduler.scheduleAsyncAtFixedRate(Duration.ZERO, Duration.ofMillis(20), () -> {
                int now = concurrent.incrementAndGet();
                maxConcurrent.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(60);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } finally {
                    concurrent.decrementAndGet();
                    runs.incrementAndGet();
                    enough.countDown();
                }
            });
            assertTrue(enough.await(5, TimeUnit.SECONDS));
        } finally {
            scheduler.close();
        }
        assertEquals(1, maxConcurrent.get());
        assertTrue(scheduler.skippedRuns() > 0, "expected skipped runs, got " + scheduler.skippedRuns());
    }

    @Test
    void closeDropsPendingDelayedTasksWithoutStallingOrInterrupting() throws Exception {
        ResilientScheduler scheduler = new ResilientScheduler(2);
        AtomicBoolean delayedRan = new AtomicBoolean();
        AtomicBoolean finished = new AtomicBoolean();
        CountDownLatch started = new CountDownLatch(1);
        scheduler.scheduleAsync(Duration.ofMinutes(5), () -> delayedRan.set(true));
        scheduler.async(() -> {
            started.countDown();
            try {
                Thread.sleep(200);
                finished.set(true);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        long begin = System.nanoTime();
        scheduler.close();
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        assertTrue(finished.get(), "in-flight task must not be interrupted");
        assertFalse(delayedRan.get());
        assertTrue(elapsedMillis < 4_000, "close() stalled for " + elapsedMillis + " ms");
    }

    @Test
    void closeWaitsForInFlightTask() throws Exception {
        ResilientScheduler scheduler = new ResilientScheduler(2);
        CountDownLatch started = new CountDownLatch(1);
        AtomicBoolean finished = new AtomicBoolean();
        scheduler.async(() -> {
            started.countDown();
            try {
                Thread.sleep(500);
            } catch (InterruptedException exception) {
                return;
            }
            finished.set(true);
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        scheduler.close();
        assertTrue(finished.get(), "close() must let in-flight tasks finish");
    }
}
