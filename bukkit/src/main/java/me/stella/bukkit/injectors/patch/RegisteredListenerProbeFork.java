package me.stella.bukkit.injectors.patch;

import me.stella.common.injectors.weave.annotation.OphanimPatch;
import me.stella.common.injectors.weave.annotation.values.PatchMode;
import me.stella.common.injectors.weave.annotation.Target;
import org.bukkit.plugin.RegisteredListener;

/**
 * @deprecated Legacy probe ID fork. Use {@link RegisteredListenerSemanticFork} instead.
 */
@Deprecated(forRemoval = true)
@OphanimPatch(
        id = "bukkit.registered-listener.probe-field",
        mode = PatchMode.CLASS_FORK,
        target = @Target(value = RegisteredListener.class),
        required = false
)
public final class RegisteredListenerProbeFork {
    public volatile int ophanim$probeId;
}
