package me.stella.common;

import me.stella.common.bootstrap.DynamicAttachmentGuard;
import me.stella.common.bootstrap.TaskDispatcherLocator;
import me.stella.common.injectors.annotations.PlatformInitialize;
import me.stella.common.injectors.annotations.PlatformShutdown;
import me.stella.common.injectors.providers.PlatformProvider;
import me.stella.common.logging.OphanimLogger;
import me.stella.common.platform.OphanimPlatform;
import me.stella.common.scheduler.TaskDispatcher;
import me.stella.common.utility.MutableReference;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.matcher.ElementMatchers;
import oshi.SystemInfo;

import java.util.logging.Level;
import java.util.logging.Logger;

@SuppressWarnings("unused")
public class OphanimLoader {

    public static MutableReference<SystemInfo> SYSTEM = MutableReference.empty();
    public static MutableReference<OphanimPlatform> PLATFORM = MutableReference.empty();
    public static MutableReference<OphanimLogger> LOGGER = MutableReference.empty();

    static {
        installDynamicAgent();
        new AgentBuilder.Default()
                .type(ElementMatchers.any())
                .transform((builder, typeDescription, classLoader, module, protectionDomain) -> builder
                        .visit(Advice.to(PlatformInitializeAdvice.class).on(ElementMatchers.isAnnotatedWith(PlatformInitialize.class)))
                        .visit(Advice.to(PlatformShutdownAdvice.class).on(ElementMatchers.isAnnotatedWith(PlatformShutdown.class)))
                ).installOnByteBuddyAgent();
    }

    private static void installDynamicAgent() {
        // Guard must run immediately before ByteBuddyAgent.install() so startup fails fast unless
        // the JVM is launched with -Djdk.attach.allowAttachSelf=true and -XX:+EnableDynamicAgentLoading.
        DynamicAttachmentGuard.ensureReady();
        ByteBuddyAgent.install();
    }

    public static class PlatformInitializeAdvice {
        @SuppressWarnings("unused")
        @Advice.OnMethodEnter
        public static void onEnter(@Advice.Origin java.lang.reflect.Method method) {
            try {
                PlatformInitialize init = method.getAnnotation(PlatformInitialize.class);
                if (init != null) {
                    Class<? extends PlatformProvider> providerClass = init.provider();
                    PlatformProvider provider = providerClass.getDeclaredConstructor().newInstance();
                    OphanimPlatform platform = provider.create();
                    PLATFORM.provide(() -> platform);
                    OphanimLoader.build(platform);
                }
            } catch (Exception e) {
                Logger.getLogger(OphanimLoader.class.getName()).log(Level.SEVERE, "Failed to initialize platform", e);
            }
        }
    }

    public static class PlatformShutdownAdvice {
        @SuppressWarnings("unused")
        @Advice.OnMethodEnter
        public static void onEnter() throws Exception {
            OphanimLoader.shutdown();
        }
    }

    @SuppressWarnings("unused")
    public static void build(OphanimPlatform platform) throws Exception {
        LOGGER.provide(() -> OphanimLogger.shared("Ophanim-" + platform.version(), java.util.logging.Level.INFO));
        TaskDispatcher.SELF.set(TaskDispatcherLocator.findDispatcher(platform.platform()));
        SYSTEM.provide(SystemInfo::new);
    }

    @SuppressWarnings("unused")
    public static OphanimLogger logger() {
        return LOGGER.provide(OphanimLogger::shared);
    }

    public static void shutdown() throws Exception {
        LOGGER.cleanupAndClear(OphanimLogger::shutdown);
        SYSTEM.clear();
        PLATFORM.clear();
    }

}
