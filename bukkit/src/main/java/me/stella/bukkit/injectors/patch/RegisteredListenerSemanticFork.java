package me.stella.bukkit.injectors.patch;

import me.stella.common.injectors.weave.annotation.ForkStaticAllowed;
import me.stella.common.injectors.weave.annotation.OphanimPatch;
import me.stella.common.injectors.weave.annotation.values.PatchMode;
import me.stella.common.injectors.weave.annotation.Target;
import org.bukkit.plugin.RegisteredListener;

/**
 * Semantic fork of RegisteredListener that adds stable string fields for telemetry identity.
 * 
 * <p>These fields are assigned once during registration setup (off hot path)
 * and read cheaply during event dispatch (hot path).
 * 
 * <p>This replaces the deprecated {@code RegisteredListenerProbeFork} which used probe IDs.
 */
@OphanimPatch(
        id = "bukkit.registered-listener.semantic-fields",
        mode = PatchMode.CLASS_FORK,
        target = @Target(value = RegisteredListener.class),
        required = false
)
public final class RegisteredListenerSemanticFork {
    
    /**
     * Full JVM class name of the listener/handler object.
     * Assigned once during registration, read on every dispatch.
     */
    public volatile String ophanim$listenerClassName;
    
    /**
     * Full JVM class name of the executor object.
     * Assigned once during registration, read on every dispatch.
     */
    public volatile String ophanim$executorClassName;
    
    /**
     * Plugin name string.
     * Assigned once during registration, read on every dispatch.
     */
    public volatile String ophanim$pluginName;
    
    /**
     * Initialize semantic fields from the RegisteredListener during construction or registration.
     * This method should be called once off the hot path.
     */
    @ForkStaticAllowed(reason = "Utility method for one-time semantic field initialization")
    public static void initializeSemanticFields(
            RegisteredListener registration,
            String listenerClassName,
            String executorClassName,
            String pluginName
    ) {
        try {
            java.lang.reflect.Field listenerField = registration.getClass().getField("ophanim$listenerClassName");
            java.lang.reflect.Field executorField = registration.getClass().getField("ophanim$executorClassName");
            java.lang.reflect.Field pluginField = registration.getClass().getField("ophanim$pluginName");
            
            listenerField.set(registration, listenerClassName != null ? listenerClassName : "unknown");
            executorField.set(registration, executorClassName != null ? executorClassName : "unknown");
            pluginField.set(registration, pluginName != null ? pluginName : "unknown");
        } catch (ReflectiveOperationException ignored) {
            // Fork not applied or fields unavailable - telemetry will use fallback
        }
    }
}
