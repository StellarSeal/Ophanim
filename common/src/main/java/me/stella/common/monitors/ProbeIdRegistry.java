package me.stella.common.monitors;

import java.util.concurrent.atomic.AtomicInteger;

public class ProbeIdRegistry {

    private static final AtomicInteger probeId = new AtomicInteger();

    public static int nextId() {
        return probeId.getAndIncrement();
    }

}
