package me.stella.common.monitors;

import me.stella.common.scheduler.ExecutionThreadType;
import me.stella.common.scheduler.TaskDispatcher;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLong;

public class TypeBasedRecorder extends AbstractRecorder {

    // Must be a power of 2 for bitwise modulo indexing
    private static final int QUEUE_CAPACITY = 65536;
    private static final int QUEUE_MASK = QUEUE_CAPACITY - 1;

    // Layer 1 (Hot Path): Primitive Multi-Producer Single-Consumer (MPSC) Ring Buffer
    // Completely allocation-free, bypassing standard object-based Node queues.
    // Stores string references (constants/stable fields) and primitive durations.
    private final String[] eventClassQueue;
    private final String[] listenerClassQueue;
    private final String[] executorClassQueue;
    private final String[] pluginNameQueue;
    private final long[] durationQueue;
    private final long[] timestampQueue;
    private final AtomicIntegerArray frameStates; // 0 = empty, 1 = readable
    private final AtomicLong writeTail;
    private final AtomicLong readHead;
    private final AtomicLong droppedFrames;

    // Layer 2 (Off-Thread): Aggregation over semantic keys
    private final java.util.concurrent.ConcurrentHashMap<SemanticMetricKey, StatisticsWindow> aggregationWindows;

    public TypeBasedRecorder() {
        this(null);
    }

    public TypeBasedRecorder(MonitorType type) {
        super(type);
        
        // Semantic queues
        this.eventClassQueue = new String[QUEUE_CAPACITY];
        this.listenerClassQueue = new String[QUEUE_CAPACITY];
        this.executorClassQueue = new String[QUEUE_CAPACITY];
        this.pluginNameQueue = new String[QUEUE_CAPACITY];
        this.durationQueue = new long[QUEUE_CAPACITY];
        this.timestampQueue = new long[QUEUE_CAPACITY];
        this.frameStates = new AtomicIntegerArray(QUEUE_CAPACITY);
        this.writeTail = new AtomicLong(0);
        this.readHead = new AtomicLong(0);
        this.droppedFrames = new AtomicLong(0);

        // Semantic aggregation
        this.aggregationWindows = new java.util.concurrent.ConcurrentHashMap<>();

        // Boot a permanent background virtual thread consumer to drain the telemetry ring buffer
        TaskDispatcher dispatcher = TaskDispatcher.SELF.get();
        if (dispatcher != null) {
            dispatcher.dispatch(ExecutionThreadType.VIRTUAL, this::drainRingBuffer);
        } else {
            Thread.ofVirtual().name("ophanim-recorder-drain").start(this::drainRingBuffer);
        }
    }

    @Override
    public void recordListener(
            String eventClassName,
            String listenerClassName,
            String executorClassName,
            String pluginName,
            long durationNanos
    ) {
        long currentTail;
        long currentHead;

        // CAS Loop to claim the next buffer index safely
        do {
            currentTail = writeTail.get();
            currentHead = readHead.get();

            // Fast failure if the queue wraps entirely (Consumer has stalled)
            if (currentTail - currentHead >= QUEUE_CAPACITY) {
                droppedFrames.incrementAndGet();
                return; // Drop telemetry payload to protect main-thread execution
            }
        } while (!writeTail.compareAndSet(currentTail, currentTail + 1));

        // Masking effectively calculates (currentTail % QUEUE_CAPACITY) cheaply
        int index = (int) (currentTail & QUEUE_MASK);

        // Store string references and primitive values
        eventClassQueue[index] = eventClassName;
        listenerClassQueue[index] = listenerClassName;
        executorClassQueue[index] = executorClassName;
        pluginNameQueue[index] = pluginName;
        durationQueue[index] = durationNanos;
        timestampQueue[index] = System.nanoTime();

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
                    // Read semantic attributes
                    String eventClass = eventClassQueue[index];
                    String listenerClass = listenerClassQueue[index];
                    String executorClass = executorClassQueue[index];
                    String pluginName = pluginNameQueue[index];
                    long duration = durationQueue[index];
                    long timestamp = timestampQueue[index];

                    frameStates.setRelease(index, 0); // Clear slot
                    readHead.lazySet(currentHead + 1); // Advance read pointer locally

                    // Ingest into aggregation layer
                    if (eventClass != null) {
                        ingestSemanticFrame(eventClass, listenerClass, executorClass, pluginName, duration);
                    }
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

    private void ingestSemanticFrame(
            String eventClass,
            String listenerClass,
            String executorClass,
            String pluginName,
            long duration
    ) {
        SemanticMetricKey key = SemanticMetricKey.listener(eventClass, listenerClass, executorClass, pluginName);
        aggregationWindows.computeIfAbsent(key, k -> new StatisticsWindow()).addSample(duration);
    }

    /**
     * Get dropped frame count for diagnostics.
     */
    public long getDroppedFrames() {
        return droppedFrames.get();
    }
    
    /**
     * Snapshot current semantic aggregation windows for diagnostics.
     *
     * <p>Copies each window's samples into a fresh array, so the result is safe for off-thread
     * consumption. Allocates; must not be called from hot paths. Transitional: replaced by the
     * Phase 1 metric registry.
     */
    public Map<SemanticMetricKey, long[]> snapshotSemanticSamples() {
        Map<SemanticMetricKey, long[]> snapshot = new HashMap<>();
        for (Map.Entry<SemanticMetricKey, StatisticsWindow> entry : aggregationWindows.entrySet()) {
            snapshot.put(entry.getKey(), entry.getValue().copySamples());
        }
        return snapshot;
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

        public long[] copySamples() {
            return Arrays.copyOf(samples, count);
        }
    }
}
