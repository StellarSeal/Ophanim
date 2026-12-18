package me.stella.common.monitors;

import me.stella.common.logging.OphanimLogger;
import me.stella.common.scheduler.ExecutionThreadType;
import me.stella.common.scheduler.TaskDispatcher;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.logging.Level;

public abstract class AbstractRecorder {

    // Registry sized precisely to the Enum length for fast, allocation-free retrieval
    private static final AtomicReferenceArray<AbstractRecorder> RECORDERS = new AtomicReferenceArray<>(MonitorType.values().length);

    // State array for non-blocking lazy initialization (0 = UNINITIALIZED, 1 = INITIALIZING, 2 = READY)
    private static final AtomicIntegerArray INIT_STATES = new AtomicIntegerArray(MonitorType.values().length);

    private static final AbstractRecorder[] FALLBACK_RECORDERS = createFallbackRecorders();

    private final MonitorType monitorType;

    public AbstractRecorder() {
        this(null);
    }

    protected AbstractRecorder(MonitorType monitorType) {
        this.monitorType = monitorType;
    }

    /**
     * Record listener timing with semantic string attributes.
     * 
     * <p>This method must be non-blocking, allocation-free on the hot path,
     * and drop frames if the queue is full rather than blocking the caller.
     * 
     * @param eventClassName full JVM class name of the event
     * @param listenerClassName full JVM class name of the listener
     * @param executorClassName full JVM class name of the executor
     * @param pluginName plugin name
     * @param durationNanos measured duration in nanoseconds
     */
    public abstract void recordListener(
            String eventClassName,
            String listenerClassName,
            String executorClassName,
            String pluginName,
            long durationNanos
    );

    // <TARGET_METHOD: getRecorder>
    public static AbstractRecorder getRecorder(MonitorType type) {
        Objects.requireNonNull(type, "type");
        int ordinal = type.ordinal();
        AbstractRecorder recorder = RECORDERS.get(ordinal);

        // Fast path: fully initialized and cached
        if (recorder != null) {
            return recorder;
        }

        // Lazy initialization phase: Lock-free CAS to ensure we only trigger the build task once per domain
        if (INIT_STATES.compareAndSet(ordinal, 0, 1)) {
            TaskDispatcher dispatcher = TaskDispatcher.SELF.get();
            if (dispatcher != null) {
                // Transport the instantiation off the main execution context using Java 21 Virtual Threads
                dispatcher.dispatch(ExecutionThreadType.VIRTUAL, () -> {
                    try {
                        // Dynamically instantiate the concrete telemetry pipeline
                        AbstractRecorder newRecorder = new TypeBasedRecorder(type);
                        RECORDERS.set(ordinal, newRecorder);
                        INIT_STATES.setRelease(ordinal, 2); // Publish the state
                    } catch (Exception e) {
                        INIT_STATES.setRelease(ordinal, 0); // Release lock to allow retry
                        OphanimLogger.shared().log(Level.SEVERE, "Failed to asynchronously initialize domain recorder for: " + type.name(), e);
                    }
                });
            } else {
                // If the TaskDispatcher hasn't bootstrapped yet, revert state
                INIT_STATES.setRelease(ordinal, 0);
            }
        }

        // Non-blocking fallback guarantee for immediate calls before initialization completes
        return FALLBACK_RECORDERS[ordinal];
    }

    public static AbstractRecorder peekRecorder(MonitorType type) {
        Objects.requireNonNull(type, "type");
        int ordinal = type.ordinal();
        AbstractRecorder recorder = RECORDERS.get(ordinal);
        return recorder == null ? FALLBACK_RECORDERS[ordinal] : recorder;
    }

    private static AbstractRecorder[] createFallbackRecorders() {
        MonitorType[] types = MonitorType.values();
        AbstractRecorder[] recorders = new AbstractRecorder[types.length];
        for (int index = 0; index < types.length; index++) {
            recorders[index] = new NoOpRecorder(types[index]);
        }
        return recorders;
    }

    private static final class NoOpRecorder extends AbstractRecorder {
        private NoOpRecorder(MonitorType type) {
            super(type);
        }

        @Override
        public void recordListener(
                String eventClassName,
                String listenerClassName,
                String executorClassName,
                String pluginName,
                long durationNanos
        ) {
            // Lock-free, allocation-free no-op
        }
    }
}
