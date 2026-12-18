package me.stella.bukkit.injectors;

import me.stella.bukkit.injectors.recognizer.BukkitPluginManagerRecognizer;
import me.stella.common.injectors.weave.OphanimWeaveBootstrap;
import me.stella.common.injectors.weave.model.PatchRegistry;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/**
 * Deep Mode entry (not invoked at boot). The patch registry is intentionally empty until Deep Mode
 * is designed; {@code RegisteredListenerSemanticFork} and
 * {@code SimplePluginManagerCallEventSemanticInjection} remain compiling but unregistered.
 */
public final class BukkitWeavingBootstrap {

    private BukkitWeavingBootstrap() {
    }

    public static void enable(JavaPlugin plugin) throws Exception {
        OphanimWeaveBootstrap bootstrap = OphanimWeaveBootstrap.SELF.provide(OphanimWeaveBootstrap::new);
        boolean enabled = bootstrap.enable(PatchRegistry.empty(), List.of(new BukkitPluginManagerRecognizer()));
        if (!enabled) {
            BukkitEventMonitorFallback.install(plugin);
        }
    }

    public static void disable(JavaPlugin plugin) throws Exception {
        OphanimWeaveBootstrap.SELF.cleanupAndClear(OphanimWeaveBootstrap::disable);
    }
}
