package me.stella.common.platform;

import me.stella.common.scheduler.TaskDispatcher;

public interface PlatformProvider {
    OphanimPlatform create();

    /** Creates the platform dispatcher; the runtime takes ownership and closes it on stop. */
    TaskDispatcher dispatcher();
}
