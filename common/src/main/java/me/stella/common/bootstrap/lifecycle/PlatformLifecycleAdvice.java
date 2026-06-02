package me.stella.common.bootstrap.lifecycle;

import me.stella.common.bootstrap.OphanimLoader;
import net.bytebuddy.asm.Advice;

import java.lang.reflect.Method;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class PlatformLifecycleAdvice {

    private static final Logger LOGGER = Logger.getLogger(PlatformLifecycleAdvice.class.getName());

    private PlatformLifecycleAdvice() {
    }

    public static final class Initialize {

        private Initialize() {
        }

        @SuppressWarnings("unused")
        @Advice.OnMethodEnter
        public static void onEnter(@Advice.Origin Method method) {
            try {
                OphanimLoader.build(method);
            } catch (Exception exception) {
                LOGGER.log(Level.SEVERE, "Failed to initialize Ophanim platform", exception);
            }
        }
    }

    public static final class Shutdown {

        private Shutdown() {
        }

        @SuppressWarnings("unused")
        @Advice.OnMethodEnter
        public static void onEnter() {
            try {
                OphanimLoader.shutdown();
            } catch (Exception exception) {
                LOGGER.log(Level.SEVERE, "Failed to shutdown Ophanim platform", exception);
            }
        }
    }
}
