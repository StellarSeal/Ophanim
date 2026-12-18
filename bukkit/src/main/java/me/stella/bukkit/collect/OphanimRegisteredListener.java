package me.stella.bukkit.collect;

import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.RegisteredListener;

/**
 * Replacement element used by the list-replacement strategy. Same listener, priority, plugin and ignoreCancelled as
 * the original, so ordering, cancellation handling and unregister by listener or plugin behave identically.
 * {@code callEvent} is inherited unchanged.
 */
final class OphanimRegisteredListener extends RegisteredListener {

    OphanimRegisteredListener(RegisteredListener original, EventExecutor timed) {
        super(original.getListener(), timed, original.getPriority(), original.getPlugin(), original.isIgnoringCancelled());
    }
}
