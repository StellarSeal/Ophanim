package me.stella.benchmarks;

import me.stella.common.metrics.ComponentId;
import me.stella.common.metrics.MetricEngine;
import me.stella.common.metrics.MetricRegistry;
import me.stella.common.metrics.MetricSlot;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;

import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Phase 1 hot-path benchmarks. Run with {@code -prof gc} to get {@code gc.alloc.rate.norm}.
 *
 * <p>JMH pitfalls:
 * <ul>
 *   <li>Server thread: engines are built in a thread-scoped {@code @Setup(Trial)}, which JMH runs on the benchmark
 *       thread, so {@code Thread.currentThread()} is the engine's server thread. The setup self-checks this by
 *       recording once, flipping and draining: the sample must show up in the main epoch, not the striped path.</li>
 *   <li>Constant folding: durations come from a pre-generated array (log-uniform, 2^10 to 2^26 ns, so every histogram
 *       octave in that range is hit) indexed by a counter held in a state field; slots and events are read from
 *       non-final arrays/fields.</li>
 *   <li>Dead code: {@code record} has side effects on shared memory and cannot be eliminated; the timed wrapper's
 *       clock pair is returned; the empty executor's work is the call itself, which stays an interface call.</li>
 *   <li>Window flips: epochs are plain longs and cannot overflow in a run; each iteration starts by flipping and
 *       draining the engine ({@code @Setup(Iteration)}) so epochs and histograms begin zeroed. Inside the ledger
 *       first-touch case the tick rolls every 256 records through {@code onHeartbeat}.</li>
 * </ul>
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 10, time = 1)
@Fork(3)
public class MetricEngineBenchmarks {

    static final int DURATIONS = 4096; // power of two
    static final int LEDGER_SLOTS = 256; // = TickLedger.ENTRIES

    static long[] durations(long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        long[] d = new long[DURATIONS];
        for (int i = 0; i < d.length; i++) {
            d[i] = (1L << (10 + r.nextInt(16))) + r.nextInt(1 << 10) * 7L;
        }
        return d;
    }

    static MetricSlot[] register(MetricRegistry reg, int n, boolean async) {
        MetricSlot[] s = new MetricSlot[n];
        for (int i = 0; i < n; i++) {
            s[i] = reg.register(new ComponentId.TaskId("bench", "Task" + i, true), async);
        }
        return s;
    }

    /** Flips and drains so every epoch is empty; valid because the benchmark thread plays both roles sequentially. */
    static void flipAndDrain(MetricEngine engine) {
        engine.onHeartbeat();
        engine.drainWindow((seq, count, total, max, in, out, buckets) -> { });
    }

    /** Engine whose server thread is the benchmark thread. */
    @State(Scope.Thread)
    public static class ServerState extends BaseState {
        @Param({"1", "64", "1024"})
        public int slotCount;

        @Setup(Level.Trial)
        public void setUp() {
            init(slotCount);
        }
    }

    /** Same engine, fixed at 256 slots (the ledger capacity of one tick). */
    @State(Scope.Thread)
    public static class LedgerState extends BaseState {
        @Setup(Level.Trial)
        public void setUp() {
            init(LEDGER_SLOTS);
        }
    }

    @State(Scope.Thread)
    public abstract static class BaseState {
        public MetricEngine engine;
        public MetricSlot[] slots;
        public long[] durations;
        public int counter;
        public int mask;

        void init(int slotCount) {
            MetricRegistry reg = new MetricRegistry();
            engine = new MetricEngine(reg, 1, Thread.currentThread());
            slots = register(reg, Math.max(slotCount, LEDGER_SLOTS), false);
            durations = durations(42);
            mask = slotCount - 1;
            verifyServerPath(engine, slots[0]);
        }

        @Setup(Level.Iteration)
        public void reset() {
            flipAndDrain(engine);
            // touch every slot once in the current tick so the ledger measures repeat touches
            for (MetricSlot s : slots) {
                engine.record(s, 1L << 12);
            }
        }
    }

    static void verifyServerPath(MetricEngine engine, MetricSlot slot) {
        engine.record(slot, 2048L);
        engine.onHeartbeat();
        boolean[] seen = new boolean[1];
        engine.drainWindow((seq, count, total, max, in, out, buckets) -> seen[0] |= count == 1L);
        if (!seen[0] || slot.hasStripedPath()) {
            throw new IllegalStateException("benchmark thread is not the engine server thread");
        }
    }

    // 1. cost floor
    @Benchmark
    public long nanoTimePair() {
        long a = System.nanoTime();
        long b = System.nanoTime();
        return b - a; // returned: JMH consumes it
    }

    // 2. server path
    @Benchmark
    public void recordServer(ServerState s) {
        int c = s.counter++;
        s.engine.record(s.slots[c & s.mask], s.durations[c & (DURATIONS - 1)]);
    }

    // 4a. ledger repeat touch: 256 slots already touched in the current tick (set in @Setup(Iteration)), tick never rolls
    @Benchmark
    public void ledgerRepeatTouch(LedgerState s) {
        int c = s.counter++;
        s.engine.record(s.slots[c & (LEDGER_SLOTS - 1)], s.durations[c & (DURATIONS - 1)]);
    }

    // 4b. ledger first touch: every record is the first of its slot in a fresh tick; 256 records then one tick roll
    @Benchmark
    @OperationsPerInvocation(LEDGER_SLOTS)
    public void ledgerFirstTouch(LedgerState s) {
        MetricSlot[] slots = s.slots;
        long[] d = s.durations;
        MetricEngine e = s.engine;
        int c = s.counter;
        for (int i = 0; i < LEDGER_SLOTS; i++) {
            e.record(slots[i], d[(c + i) & (DURATIONS - 1)]);
        }
        s.counter = c + LEDGER_SLOTS;
        e.onHeartbeat();
    }

    // 4c. the tick roll alone, to subtract from 4b (per 256 records, so compare after dividing by 256 yourself)
    @Benchmark
    public void tickRollOnly(LedgerState s) {
        s.engine.onHeartbeat();
    }

    /** One engine and one async-capable slot shared by all benchmark threads; none of them is the server thread. */
    @State(Scope.Benchmark)
    public static class StripedShared {
        public MetricEngine engine;
        public MetricSlot slot;

        @Setup(Level.Trial)
        public void setUp() {
            MetricRegistry reg = new MetricRegistry();
            Thread never = new Thread(() -> { }, "bench-server-stand-in"); // never started: no caller matches
            engine = new MetricEngine(reg, 1, never);
            slot = reg.register(new ComponentId.TaskId("bench", "Striped", false), true);
        }
    }

    @State(Scope.Thread)
    public static class StripedThread {
        public long[] durations;
        public int counter;

        @Setup(Level.Trial)
        public void setUp() {
            durations = durations(System.nanoTime());
        }
    }

    // 3. striped path, contended slot
    @Benchmark
    @Threads(1)
    public void recordStriped1(StripedShared sh, StripedThread t) {
        sh.engine.record(sh.slot, t.durations[t.counter++ & (DURATIONS - 1)]);
    }

    @Benchmark
    @Threads(8)
    public void recordStriped8(StripedShared sh, StripedThread t) {
        sh.engine.record(sh.slot, t.durations[t.counter++ & (DURATIONS - 1)]);
    }

    // 5. empty executor vs the listener-collector wrapper
    public interface Listener { }

    public static final class EventA implements Listener { }

    public static final class EventB implements Listener { }

    /** What the Phase 2a listener collector will do around an executor call. */
    static final class TimedExecutor {
        private final Class<?> eventType;
        private final Consumer<Object> delegate;
        private final MetricEngine engine;
        private final MetricSlot slot;

        TimedExecutor(Class<?> eventType, Consumer<Object> delegate, MetricEngine engine, MetricSlot slot) {
            this.eventType = eventType;
            this.delegate = delegate;
            this.engine = engine;
            this.slot = slot;
        }

        void execute(Object event) {
            if (!eventType.isInstance(event)) {
                return;
            }
            long start = System.nanoTime();
            try {
                delegate.accept(event);
            } finally {
                engine.record(slot, System.nanoTime() - start);
            }
        }
    }

    @State(Scope.Thread)
    public static class ExecutorState {
        public Consumer<Object> empty;
        public TimedExecutor timed;
        public Object[] events;
        public int counter;
        public long sideEffect;
        public MetricEngine engine;

        @Setup(Level.Trial)
        public void setUp() {
            MetricRegistry reg = new MetricRegistry();
            engine = new MetricEngine(reg, 1, Thread.currentThread());
            MetricSlot slot = reg.register(new ComponentId.TaskId("bench", "Executor", true), false);
            verifyServerPath(engine, slot);
            // non-constant executor, so the call stays an interface call and is not folded away
            empty = event -> { };
            timed = new TimedExecutor(Listener.class, empty, engine, slot);
            events = new Object[] {new EventA(), new EventB(), new EventA(), new EventB()};
        }

        @Setup(Level.Iteration)
        public void reset() {
            flipAndDrain(engine);
        }
    }

    @Benchmark
    public void executorEmpty(ExecutorState s) {
        s.empty.accept(s.events[s.counter++ & 3]);
    }

    @Benchmark
    public void executorTimed(ExecutorState s) {
        s.timed.execute(s.events[s.counter++ & 3]);
    }
}
