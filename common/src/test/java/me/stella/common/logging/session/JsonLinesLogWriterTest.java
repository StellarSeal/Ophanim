package me.stella.common.logging.session;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class JsonLinesLogWriterTest {

    @TempDir
    Path dir;

    private static String record(int thread, int seq) {
        return JsonEncoder.object().field("t", thread).field("n", seq).build();
    }

    private static long validLines(Path file) throws Exception {
        long count = 0;
        for (String line : Files.readAllLines(file)) {
            StrictJson.parseObject(line);
            count++;
        }
        return count;
    }

    @Test
    void closeDrainsAllQueuedRecords() throws Exception {
        Path file = dir.resolve("drain.jsonl");
        JsonLinesLogWriter writer = new JsonLinesLogWriter(file);
        int total = 10_000;
        for (int i = 0; i < total; i++) {
            writer.enqueue(record(0, i));
        }
        writer.close();

        assertEquals(total, validLines(file));
        assertEquals(total, writer.writtenCount());
        assertEquals(0, writer.droppedCount());
    }

    @Test
    void concurrentProducersRacingCloseAccountForEveryRecord() throws Exception {
        Path file = dir.resolve("race.jsonl");
        JsonLinesLogWriter writer = new JsonLinesLogWriter(file);
        int threads = 8;
        int perThread = 5_000;
        AtomicLong attempted = new AtomicLong();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                int id = t;
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        writer.enqueue(record(id, i));
                        attempted.incrementAndGet();
                    }
                    return null;
                }));
            }
            start.countDown();
            Thread.sleep(2);
            writer.close();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals((long) threads * perThread, attempted.get());
        assertEquals(attempted.get(), writer.writtenCount() + writer.droppedCount());
        assertEquals(writer.writtenCount(), validLines(file));
    }

    @Test
    void callsAfterCloseAreCountedAsDropped() throws Exception {
        Path file = dir.resolve("late.jsonl");
        JsonLinesLogWriter writer = new JsonLinesLogWriter(file);
        writer.enqueue(record(0, 0));
        writer.close();
        writer.enqueue(record(0, 1));
        writer.writeSessionEnd("s", 1L, "late");
        writer.close();

        assertEquals(1, validLines(file));
        assertEquals(1, writer.writtenCount());
        assertEquals(2, writer.droppedCount());
    }

    @Test
    void commitFlushesWithoutClosing() throws Exception {
        Path file = dir.resolve("commit.jsonl");
        try (JsonLinesLogWriter writer = new JsonLinesLogWriter(file)) {
            writer.writeSessionEnd("s", 1L, "x");
            writer.commit();
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (Files.size(file) == 0 && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(1, validLines(file));
        }
    }
}
