package me.stella.common.monitors;

import me.stella.common.math.MonitorMath;
import me.stella.common.scheduler.ExecutionThreadType;
import me.stella.common.scheduler.TaskDispatcher;

import java.util.AbstractCollection;
import java.util.Collection;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;

public class TypeBasedRecorder extends AbstractRecorder {

    // Must be a power of 2 for bitwise modulo indexing
    private static final int QUEUE_CAPACITY = 65536;
    private static final int QUEUE_MASK = QUEUE_CAPACITY - 1;

    // Layer 1 (Hot Path): Primitive Multi-Producer Single-Consumer (MPSC) Ring Buffer
    // Completely allocation-free, bypassing standard object-based Node queues.
    private final int[] probeQueue;
    private final long[] durationQueue;
    private final AtomicIntegerArray frameStates; // 0 = empty, 1 = readable
    private final AtomicLong writeTail;
    private final AtomicLong readHead;

    // Layer 2 (Off-Thread): Aggregation over the primitive probe id
    private StatisticsWindow[] aggregationWindows;

    public TypeBasedRecorder() {
        this(null);
    }

    public TypeBasedRecorder(MonitorType type) {
        super(type);
        this.probeQueue = new int[QUEUE_CAPACITY];
        this.durationQueue = new long[QUEUE_CAPACITY];
        this.frameStates = new AtomicIntegerArray(QUEUE_CAPACITY);
        this.writeTail = new AtomicLong(0);
        this.readHead = new AtomicLong(0);

        this.aggregationWindows = new StatisticsWindow[256]; // Will dynamically resize

        // Boot a permanent background virtual thread consumer to drain the telemetry ring buffer
        TaskDispatcher dispatcher = TaskDispatcher.SELF.get();
        if (dispatcher != null) {
            dispatcher.dispatch(ExecutionThreadType.VIRTUAL, this::drainRingBuffer);
        } else {
            Thread.ofVirtual().name("ophanim-recorder-drain").start(this::drainRingBuffer);
        }
    }

    @Override
    public void record(int probeId, long executionTimeNanos) {
        long currentTail;
        long currentHead;

        // CAS Loop to claim the next buffer index safely
        do {
            currentTail = writeTail.get();
            currentHead = readHead.get();

            // Fast failure if the queue wraps entirely (Consumer has stalled)
            if (currentTail - currentHead >= QUEUE_CAPACITY) {
                return; // Drop telemetry payload to protect main-thread execution
            }
        } while (!writeTail.compareAndSet(currentTail, currentTail + 1));

        // Masking effectively calculates (currentTail % QUEUE_CAPACITY) cheaply
        int index = (int) (currentTail & QUEUE_MASK);

        probeQueue[index] = probeId;
        durationQueue[index] = executionTimeNanos;

        // Release semantic ensures visibility to the consumer thread AFTER payload is written
        frameStates.setRelease(index, 1);
    }

    private void drainRingBuffer() {
        while (!Thread.currentThread().isInterrupted()) {
            long currentHead = readHead.get();

            if (currentHead < writeTail.get()) {
                int index = (int) (currentHead & QUEUE_MASK);

                // Acquire semantic safely checks if the producer has finalized the payload
                if (frameStates.getAcquire(index) == 1) {
                    int probeId = probeQueue[index];
                    long duration = durationQueue[index];

                    frameStates.setRelease(index, 0); // Clear slot
                    readHead.lazySet(currentHead + 1); // Advance read pointer locally

                    ingestIntoAggregationLayer(probeId, duration);
                    continue;
                }
            } else {
                // Prevent CPU spin locking if queue is currently empty
                try {
                    Thread.sleep(1);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private void ingestIntoAggregationLayer(int probeId, long duration) {
        if (probeId >= aggregationWindows.length) {
            int newCapacity = Math.max(aggregationWindows.length * 2, probeId + 16);
            StatisticsWindow[] expanded = new StatisticsWindow[newCapacity];
            System.arraycopy(aggregationWindows, 0, expanded, 0, aggregationWindows.length);
            aggregationWindows = expanded;
        }

        if (aggregationWindows[probeId] == null) {
            aggregationWindows[probeId] = new StatisticsWindow();
        }

        aggregationWindows[probeId].addSample(duration);
    }

    // Mathematical Exposures (Accessible asynchronously for WebSocket / Inspector dispatch)
    public double getMeanExecution(int probeId) {
        if (probeId >= aggregationWindows.length || aggregationWindows[probeId] == null) return 0.0D;
        return MonitorMath.mean(aggregationWindows[probeId].asCollection());
    }

    public double getStandardDeviation(int probeId) {
        if (probeId >= aggregationWindows.length || aggregationWindows[probeId] == null) return 0.0D;
        return MonitorMath.standardDeviation(aggregationWindows[probeId].asCollection(), getMeanExecution(probeId));
    }

    /**
     * A primitive ring buffer exclusively for maintaining statistical bounds
     */
    private static class StatisticsWindow {
        private static final int MAX_SAMPLES = 100;
        private final long[] samples = new long[MAX_SAMPLES];
        private int pointer = 0;
        private int count = 0;

        public void addSample(long timeNanos) {
            samples[pointer] = timeNanos;
            pointer = (pointer + 1) % MAX_SAMPLES;
            if (count < MAX_SAMPLES) count++;
        }

        /**
         * Ephemeral boxed collection mapping required strictly to interface with MonitorMath
         * without altering its established parameter type constraints.
         */
        public Collection<Long> asCollection() {
            return new AbstractCollection<>() {
                @Override
                public Iterator<Long> iterator() {
                    return new Iterator<>() {
                        private int idx = 0;
                        @Override
                        public boolean hasNext() { return idx < count; }
                        @Override
                        public Long next() { return samples[idx++]; } // Implicit boxing
                    };
                }
                @Override
                public int size() {
                    return count;
                }
            };
        }
    }
}
