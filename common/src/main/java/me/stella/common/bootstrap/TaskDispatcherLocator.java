package me.stella.common.bootstrap;

import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.TaskDispatcher;

/**
 * Transitional stub. The Guava classpath scan was removed with the Guava dependency (D19);
 * it never matched anything. WP-B2 deletes this class and sources the dispatcher from the
 * {@code PlatformProvider}.
 */
public class TaskDispatcherLocator {

    public static TaskDispatcher findDispatcher(ServerPlatform platform) {
        return null;
    }

}
