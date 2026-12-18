package me.stella.velocity.injectors;

import me.stella.common.injectors.weave.OphanimWeaveBootstrap;
import me.stella.common.injectors.weave.model.PatchRegistry;
import me.stella.velocity.OphanimVelocity;

import java.util.List;

/** Deep Mode entry (not invoked at boot); registry is empty. */
public final class VelocityWeavingBootstrap {

    private VelocityWeavingBootstrap() {
    }

    public static void enable(OphanimVelocity plugin) throws Exception {
        OphanimWeaveBootstrap bootstrap = OphanimWeaveBootstrap.SELF.provide(OphanimWeaveBootstrap::new);
        bootstrap.enable(PatchRegistry.empty(), List.of());
    }

    public static void disable(OphanimVelocity plugin) throws Exception {
        OphanimWeaveBootstrap.SELF.cleanupAndClear(OphanimWeaveBootstrap::disable);
    }
}
