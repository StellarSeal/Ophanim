package me.stella.common.platform;

import me.stella.common.scheduler.TaskDispatcher;

public interface PlatformProvider {
    OphanimPlatform create();

    /** Creates the platform dispatcher; the runtime takes ownership and closes it on stop. */
    TaskDispatcher dispatcher();

    /**
     * Handler that routes Ophanim log records into the platform's own logger. Records are forwarded as-is
     * (level, message, throwable); the platform adds its own prefix and timestamp.
     */
    java.util.logging.Handler logHandler();
}
