package me.stella.common.monitors;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * @deprecated Legacy probe ID generation. Use semantic attributes instead.
 */
@Deprecated(forRemoval = true)
public class ProbeIdRegistry {

    private static final AtomicInteger probeId = new AtomicInteger();

    /**
     * @deprecated Legacy probe ID generation. Use semantic attributes instead.
     */
    @Deprecated(forRemoval = true)
    public static int nextId() {
        return probeId.getAndIncrement();
    }

}
