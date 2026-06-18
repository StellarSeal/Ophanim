package me.stella.common.injectors.weave.runtime;

import me.stella.common.monitors.ProbeIdRegistry;

import java.lang.reflect.Field;

/**
 * @deprecated Legacy probe ID assignment. Use semantic field initialization instead.
 */
@Deprecated(forRemoval = true)
public final class OphanimProbeRegistry {

    public static final String PROBE_ID_FIELD = "ophanim$probeId";

    private OphanimProbeRegistry() {
    }

    /**
     * @deprecated Legacy probe ID assignment. Use semantic field initialization instead.
     */
    @Deprecated(forRemoval = true)
    public static void assignProbeId(Object target) {
        if (target == null) {
            return;
        }

        try {
            Field field = target.getClass().getField(PROBE_ID_FIELD);
            int existing = field.getInt(target);
            if (existing <= 0) {
                field.setInt(target, ProbeIdRegistry.nextId() + 1);
            }
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Failed to assign Ophanim probe id to "
                    + target.getClass().getName(), exception);
        }
    }
}
