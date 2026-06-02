package me.stella.common.bootstrap.lifecycle;

import me.stella.common.bootstrap.OphanimLoader;
import me.stella.common.injectors.annotations.PlatformShutdown;

import java.lang.reflect.Method;

public final class PlatformLifecycleInvoker {

    private PlatformLifecycleInvoker() {
    }

    public static void initialize(Object target, String methodName) throws Exception {
        OphanimLoader.build(lifecycleMethod(target, methodName));
    }

    public static void shutdown(Object target, String methodName) throws Exception {
        Method method = lifecycleMethod(target, methodName);
        if (!method.isAnnotationPresent(PlatformShutdown.class)) {
            throw new IllegalArgumentException("Lifecycle method is missing @PlatformShutdown: " + method);
        }
        OphanimLoader.shutdown();
    }

    private static Method lifecycleMethod(Object target, String methodName) throws NoSuchMethodException {
        if (target == null) {
            throw new IllegalArgumentException("Lifecycle target cannot be null");
        }
        return target.getClass().getMethod(methodName);
    }
}
