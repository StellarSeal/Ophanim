package me.stella.common.bootstrap;

import me.stella.common.injectors.annotations.PlatformInitialize;
import me.stella.common.logging.OphanimLogger;
import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.PlatformProvider;
import me.stella.common.scheduler.TaskDispatcher;
import me.stella.common.utility.MutableReference;
import me.stella.common.bootstrap.lifecycle.PlatformLifecycleBootstrap;
import oshi.SystemInfo;

import java.lang.reflect.Method;
import java.util.logging.Level;

@SuppressWarnings("unused")
public final class OphanimLoader {

    public static final MutableReference<SystemInfo> SYSTEM = MutableReference.empty();
    public static final MutableReference<OphanimPlatform> PLATFORM = MutableReference.empty();
    public static final MutableReference<OphanimLogger> LOGGER = MutableReference.empty();

    static {
        PlatformLifecycleBootstrap.install();
    }

    private OphanimLoader() {
    }

    public static boolean dynamicAgentAvailable() {
        return PlatformLifecycleBootstrap.dynamicAgentAvailable();
    }

    public static void build(Method lifecycleMethod) throws Exception {
        PlatformInitialize initialization = lifecycleMethod.getAnnotation(PlatformInitialize.class);
        if (initialization == null) {
            throw new IllegalArgumentException("Lifecycle method is missing @PlatformInitialize: " + lifecycleMethod);
        }
        build(initialization);
    }

    public static void build(PlatformInitialize initialization) throws Exception {
        Class<? extends PlatformProvider> providerClass = initialization.provider();
        PlatformProvider provider = providerClass.getDeclaredConstructor().newInstance();
        build(provider.create());
    }

    private static synchronized void build(OphanimPlatform platform) throws Exception {
        if (platform == null) {
            throw new IllegalArgumentException("Platform provider returned null");
        }
        LOGGER.provide(() -> OphanimLogger.shared("Ophanim-" + platform.version(), Level.INFO));
        if (!PLATFORM.isSet()) {
            PLATFORM.set(platform);
        }
        if (!TaskDispatcher.SELF.isSet()) {
            TaskDispatcher.SELF.set(TaskDispatcherLocator.findDispatcher(platform.platform()));
        }
        SYSTEM.provide(SystemInfo::new);
    }

    public static OphanimLogger logger() {
        return LOGGER.provide(OphanimLogger::shared);
    }

    public static synchronized void shutdown() {
        // Shutdown diagnostics and logging services first to capture final state
        me.stella.common.diagnostics.StatisticalDiagnosticService.SELF.cleanupAndClear(
                service -> {
                    try {
                        service.close();
                    } catch (Exception e) {
                        OphanimLogger.shared().log(Level.WARNING, "Failed to close diagnostic service", e);
                    }
                }
        );
        
        me.stella.common.logging.session.SessionLogManager.SELF.cleanupAndClear(
                manager -> {
                    try {
                        manager.close();
                    } catch (Exception e) {
                        OphanimLogger.shared().log(Level.WARNING, "Failed to close session log manager", e);
                    }
                }
        );
        
        LOGGER.cleanupAndClear(OphanimLogger::shutdown);
        SYSTEM.clear();
        PLATFORM.clear();
        TaskDispatcher.SELF.clear();
    }
}
