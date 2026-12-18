package me.stella.bukkit.injectors;

import me.stella.bukkit.injectors.patch.RegisteredListenerSemanticFork;
import me.stella.bukkit.injectors.patch.SimplePluginManagerCallEventSemanticInjection;
import me.stella.bukkit.injectors.recognizer.BukkitPluginManagerRecognizer;
import me.stella.common.bootstrap.lifecycle.PlatformLifecycleBootstrap;
import me.stella.common.bootstrap.lifecycle.PlatformLifecycleInvoker;
import me.stella.common.injectors.weave.OphanimWeaveBootstrap;
import me.stella.common.injectors.weave.model.PatchRegistry;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class BukkitWeavingBootstrap {

    private BukkitWeavingBootstrap() {
    }

    public static void enable(JavaPlugin plugin) throws Exception {
        initializeLifecycleFallback(plugin);
        PatchRegistry registry = PatchRegistry.of(
                RegisteredListenerSemanticFork.class,
                SimplePluginManagerCallEventSemanticInjection.class
        );
        OphanimWeaveBootstrap bootstrap = OphanimWeaveBootstrap.SELF.provide(OphanimWeaveBootstrap::new);
        boolean enabled = bootstrap.enable(registry, List.of(new BukkitPluginManagerRecognizer()));
        if (!enabled) {
            BukkitEventMonitorFallback.install(plugin);
        }
    }

    public static void disable(JavaPlugin plugin) throws Exception {
        shutdownLifecycleFallback(plugin);
        OphanimWeaveBootstrap.SELF.cleanupAndClear(OphanimWeaveBootstrap::disable);
    }

    private static void initializeLifecycleFallback(JavaPlugin plugin) throws Exception {
        if (!PlatformLifecycleBootstrap.dynamicAgentAvailable()) {
            PlatformLifecycleInvoker.initialize(plugin, "onEnable");
        }
    }

    private static void shutdownLifecycleFallback(JavaPlugin plugin) throws Exception {
        if (!PlatformLifecycleBootstrap.dynamicAgentAvailable()) {
            PlatformLifecycleInvoker.shutdown(plugin, "onDisable");
        }
    }
}
