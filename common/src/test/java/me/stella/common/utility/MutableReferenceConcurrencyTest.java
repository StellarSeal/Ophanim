package me.stella.common.utility;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MutableReferenceConcurrencyTest {

    private static final int THREADS = 64;

    @Test
    void provideInvokesSupplierExactlyOnce() throws Exception {
        MutableReference<Object> reference = MutableReference.empty();
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<Object>> results = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return reference.provide(() -> {
                        calls.incrementAndGet();
                        Thread.onSpinWait();
                        return new Object();
                    });
                }));
            }
            start.countDown();
            Object first = results.get(0).get();
            for (Future<Object> result : results) {
                assertSame(first, result.get());
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, calls.get());
    }

    @Test
    void cleanupAndClearRunsCleanupOnce() throws Exception {
        MutableReference<Object> reference = MutableReference.of(new Object());
        AtomicInteger cleanups = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<?>> results = new ArrayList<>();
            for (int i = 0; i < THREADS; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    reference.cleanupAndClear(value -> cleanups.incrementAndGet());
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> result : results) {
                result.get();
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, cleanups.get());
        assertFalse(reference.isSet());
    }

    @Test
    void setStillNotifiesDispatcher() {
        MutableReference<String> reference = MutableReference.empty();
        AtomicInteger notified = new AtomicInteger();
        reference.registerDispatcher(value -> notified.incrementAndGet());
        reference.set("a");
        reference.provide(() -> "b");
        reference.clear();
        assertEquals(1, notified.get());
    }
}
