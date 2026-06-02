package me.stella.common.bootstrap.lifecycle;

import me.stella.common.bootstrap.DynamicAttachmentGuard;
import me.stella.common.injectors.annotations.PlatformInitialize;
import me.stella.common.injectors.annotations.PlatformShutdown;
import net.bytebuddy.agent.ByteBuddyAgent;
import net.bytebuddy.agent.builder.AgentBuilder;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.matcher.ElementMatchers;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class PlatformLifecycleBootstrap {

    private static final Logger LOGGER = Logger.getLogger(PlatformLifecycleBootstrap.class.getName());
    private static final AtomicBoolean INSTALL_ATTEMPTED = new AtomicBoolean(false);
    private static volatile boolean dynamicAgentAvailable;

    private PlatformLifecycleBootstrap() {
    }

    public static void install() {
        if (!INSTALL_ATTEMPTED.compareAndSet(false, true)) {
            return;
        }

        dynamicAgentAvailable = installDynamicAgent();
        if (dynamicAgentAvailable) {
            installPlatformLifecycleAdvice();
        }
    }

    public static boolean dynamicAgentAvailable() {
        return dynamicAgentAvailable;
    }

    private static void installPlatformLifecycleAdvice() {
        new AgentBuilder.Default()
                .with(AgentBuilder.RedefinitionStrategy.RETRANSFORMATION)
                .type(ElementMatchers.declaresMethod(
                        ElementMatchers.isAnnotatedWith(PlatformInitialize.class)
                                .or(ElementMatchers.isAnnotatedWith(PlatformShutdown.class))
                ))
                .transform((builder, typeDescription, classLoader, module, protectionDomain) -> builder
                        .visit(Advice.to(PlatformLifecycleAdvice.Initialize.class)
                                .on(ElementMatchers.isAnnotatedWith(PlatformInitialize.class)))
                        .visit(Advice.to(PlatformLifecycleAdvice.Shutdown.class)
                                .on(ElementMatchers.isAnnotatedWith(PlatformShutdown.class)))
                )
                .installOnByteBuddyAgent();
    }

    private static boolean installDynamicAgent() {
        try {
            DynamicAttachmentGuard.ensureReady();
            ByteBuddyAgent.install();
            return true;
        } catch (Throwable throwable) {
            LOGGER.log(
                    Level.WARNING,
                    "Dynamic lifecycle instrumentation unavailable; Ophanim will use platform lifecycle fallback",
                    throwable
            );
            return false;
        }
    }
}
