package me.stella.bukkit.collect;

import me.stella.common.metrics.MetricEngine;
import me.stella.common.metrics.MetricRegistry;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

final class CollectTestSupport {

    private CollectTestSupport() {
    }

    /** Minimal Plugin stub: only getName is implemented; equality is identity. */
    static Plugin plugin(String name) {
        return (Plugin) Proxy.newProxyInstance(CollectTestSupport.class.getClassLoader(), new Class<?>[] {Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "StubPlugin[" + name + "]";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    static class BaseEvent extends Event implements Cancellable {
        private final HandlerList list;
        private boolean cancelled;

        BaseEvent(HandlerList list) {
            this.list = list;
        }

        @Override
        public HandlerList getHandlers() {
            return list;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void setCancelled(boolean cancel) {
            cancelled = cancel;
        }
    }

    static final class SubEvent extends BaseEvent {
        SubEvent(HandlerList list) {
            super(list);
        }
    }

    /** What SimplePluginManager.fireEvent does, minus logging: exceptions propagate. */
    static void fire(Event event) throws EventException {
        for (RegisteredListener rl : event.getHandlers().getRegisteredListeners()) {
            rl.callEvent(event);
        }
    }

    /** Engine whose "server thread" is the calling thread, so tests run on it. */
    static final class Rig {
        final MetricRegistry registry = new MetricRegistry();
        final MetricEngine engine = new MetricEngine(registry, Thread.currentThread());
        final RecordingGate gate = new RecordingGate(Thread.currentThread());

        Rig() {
            gate.setRecording(true);
        }

        ListenerInterceptor interceptor(boolean swap) {
            return new ListenerInterceptor(engine, gate, swap, rl -> false);
        }

        /** Per-method sample counts of the current window (server thread = reader here). */
        Map<String, Long> counts() {
            engine.tryFlip();
            Map<String, Long> out = new HashMap<>();
            engine.drainWindow((MetricEngine.WindowSink) (slot, count, total, max, in, out2, buckets) -> {
                if (slot.component() instanceof me.stella.common.metrics.ComponentId.ListenerId id) {
                    out.merge(id.declaringClass() + "#" + id.method(), count, Long::sum);
                }
            });
            return out;
        }
    }
}
