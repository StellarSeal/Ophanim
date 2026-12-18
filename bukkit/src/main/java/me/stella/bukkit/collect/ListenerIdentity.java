package me.stella.bukkit.collect;

import me.stella.common.metrics.ComponentId;
import me.stella.common.metrics.ExecutorNames;
import org.bukkit.event.Event;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.RegisteredListener;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Resolves the semantic identity of a registered listener. Wrap time only (uses reflection).
 *
 * <p>Preferred source: the static {@code METHOD} field of Paper's hidden-class executors (spike S2), which gives the
 * handler's declaring class, name and event type. Otherwise the identity is plugin + listener class + normalized
 * executor class, and the declared event is {@code Event.class} (time everything). The {@link ComponentId.ListenerId}
 * holds strings only; {@code declaredEvent} is a class and must only be kept inside the executor.
 */
final class ListenerIdentity {

    record Identity(ComponentId.ListenerId id, Class<? extends Event> declaredEvent, boolean fromMethod) {
    }

    private ListenerIdentity() {
    }

    static Identity resolve(RegisteredListener rl, EventExecutor executor) {
        String plugin = rl.getPlugin().getName();
        String priority = rl.getPriority().name();
        Method m = recoverMethod(executor);
        if (m != null && m.getParameterCount() > 0 && Event.class.isAssignableFrom(m.getParameterTypes()[0])) {
            @SuppressWarnings("unchecked")
            Class<? extends Event> event = (Class<? extends Event>) m.getParameterTypes()[0];
            return new Identity(new ComponentId.ListenerId(plugin, m.getDeclaringClass().getName(), m.getName(),
                    event.getName(), priority), event, true);
        }
        return new Identity(new ComponentId.ListenerId(plugin, rl.getListener().getClass().getName(),
                ExecutorNames.normalize(executor.getClass().getName()), Event.class.getName(), priority),
                Event.class, false);
    }

    private static Method recoverMethod(EventExecutor executor) {
        try {
            Field f = executor.getClass().getDeclaredField("METHOD");
            if (!Modifier.isStatic(f.getModifiers()) || f.getType() != Method.class) {
                return null;
            }
            f.setAccessible(true);
            return (Method) f.get(null);
        } catch (Throwable t) {
            return null;
        }
    }
}
