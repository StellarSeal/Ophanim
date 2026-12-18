package me.stella.common.bootstrap;

import me.stella.common.injectors.annotations.PlatformInitialize;
import me.stella.common.logging.OphanimLogger;
import me.stella.common.platform.OphanimPlatform;
import me.stella.common.platform.PlatformProvider;
import me.stella.common.scheduler.TaskDispatcher;
import me.stella.common.utility.MutableReference;
import me.stella.common.bootstrap.lifecycle.PlatformLifecycleBootstrap;

import java.lang.reflect.Method;
import java.util.logging.Handler;
import java.util.logging.Level;

@SuppressWarnings("unused")
public final class OphanimLoader {

    public static final MutableReference<OphanimPlatform> PLATFORM = MutableReference.empty();
    public static final MutableReference<OphanimLogger> LOGGER = MutableReference.empty();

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
        build(provider);
    }

    static synchronized void build(PlatformProvider provider) throws Exception {
        OphanimPlatform platform = provider.create();
        if (platform == null) {
            throw new IllegalArgumentException("Platform provider returned null");
        }
        OphanimRuntime existing = OphanimRuntime.SELF.get();
        if (existing != null && existing.state() == OphanimRuntime.State.STARTED) {
            return;
        }
        TaskDispatcher dispatcher = provider.dispatcher();
        if (dispatcher == null) {
            throw new IllegalArgumentException("Platform provider returned no dispatcher");
        }
        OphanimLogger logger = LOGGER.provide(() -> OphanimLogger.shared("Ophanim-" + platform.version(), Level.INFO));
        Handler handler = provider.logHandler();
        if (handler != null) {
            logger.replaceHandler(handler);
        }
        PLATFORM.set(platform);
        new OphanimRuntime(platform, dispatcher, logger).start();
    }

    public static OphanimLogger logger() {
        return LOGGER.provide(OphanimLogger::shared);
    }

    public static synchronized void shutdown() {
        OphanimRuntime.SELF.cleanupAndClear(OphanimRuntime::stop);
        LOGGER.cleanupAndClear(OphanimLogger::shutdown);
        PLATFORM.clear();
    }
}
