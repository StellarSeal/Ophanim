package me.stella.bukkit.injectors.patch;

import me.stella.common.injectors.weave.annotation.At;
import me.stella.common.injectors.weave.annotation.BeforeResult;
import me.stella.common.injectors.weave.annotation.InjectFunction;
import me.stella.common.injectors.weave.annotation.values.InjectionMode;
import me.stella.common.injectors.weave.annotation.Invocation;
import me.stella.common.injectors.weave.annotation.values.InvokeKind;
import me.stella.common.injectors.weave.annotation.MethodTarget;
import me.stella.common.injectors.weave.annotation.OphanimPatch;
import me.stella.common.injectors.weave.annotation.values.PatchMode;
import me.stella.common.injectors.weave.annotation.Receiver;
import me.stella.common.injectors.weave.annotation.values.SmartPolicy;
import me.stella.common.injectors.weave.annotation.values.StatementKind;
import me.stella.common.injectors.weave.annotation.Target;
import me.stella.common.injectors.weave.runtime.OphanimBridge;
import org.bukkit.event.Event;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;

/**
 * Semantic listener timing injection that emits string-based telemetry attributes.
 * 
 * <p>This replaces the deprecated {@code SimplePluginManagerCallEventInjection} which used probe IDs.
 * 
 * <p>The transform engine recognizes this patch ID and generates an optimized inline wrapper
 * that reads semantic fields from the forked RegisteredListener and emits via
 * {@link OphanimBridge#emitListenerTiming}.
 */
@OphanimPatch(
        id = "bukkit.simple-plugin-manager.call-event.listener-timing-semantic",
        mode = PatchMode.FUNCTION_INJECTION,
        target = @Target(
                value = PluginManager.class,
                smart = true,
                smartPolicy = SmartPolicy.API_IMPLEMENTATION_AND_STRUCTURAL
        ),
        required = false
)
@InjectFunction(
        method = @MethodTarget(
                name = "callEvent",
                parameterTypes = {Event.class},
                returnType = void.class
        ),
        at = @At(
                kind = StatementKind.INVOCATION,
                invocation = @Invocation(
                        owner = RegisteredListener.class,
                        name = "callEvent",
                        parameterTypes = {Event.class},
                        returnType = void.class,
                        invokeKind = InvokeKind.VIRTUAL
                )
        ),
        inject = InjectionMode.BEFORE_AND_AFTER,
        ordinal = 0,
        requireUnique = false
)
public final class SimplePluginManagerCallEventSemanticInjection {

    public static long before(@Receiver RegisteredListener registration) {
        return OphanimBridge.listenerTimingStart();
    }

    public static void after(@Receiver RegisteredListener registration, @BeforeResult long start) {
        OphanimBridge.listenerTimingAfter(start);
    }
}
