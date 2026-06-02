package me.stella.velocity.injectors;

import me.stella.common.bootstrap.lifecycle.PlatformLifecycleBootstrap;
import me.stella.common.bootstrap.lifecycle.PlatformLifecycleInvoker;
import me.stella.common.injectors.weave.OphanimWeaveBootstrap;
import me.stella.common.injectors.weave.model.PatchRegistry;
import me.stella.velocity.OphanimVelocity;

import java.util.List;

public final class VelocityWeavingBootstrap {

    private VelocityWeavingBootstrap() {
    }

    public static void enable(OphanimVelocity plugin) throws Exception {
        initializeLifecycleFallback(plugin);
        OphanimWeaveBootstrap bootstrap = OphanimWeaveBootstrap.SELF.provide(OphanimWeaveBootstrap::new);
        bootstrap.enable(PatchRegistry.empty(), List.of());
    }

    public static void disable(OphanimVelocity plugin) throws Exception {
        shutdownLifecycleFallback(plugin);
        OphanimWeaveBootstrap.SELF.cleanupAndClear(OphanimWeaveBootstrap::disable);
    }

    private static void initializeLifecycleFallback(OphanimVelocity plugin) throws Exception {
        if (!PlatformLifecycleBootstrap.dynamicAgentAvailable()) {
            PlatformLifecycleInvoker.initialize(plugin, "initialize");
        }
    }

    private static void shutdownLifecycleFallback(OphanimVelocity plugin) throws Exception {
        if (!PlatformLifecycleBootstrap.dynamicAgentAvailable()) {
            PlatformLifecycleInvoker.shutdown(plugin, "shutdown");
        }
    }
}
