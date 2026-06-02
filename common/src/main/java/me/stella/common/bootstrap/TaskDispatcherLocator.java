package me.stella.common.bootstrap;

import com.google.common.reflect.ClassPath;
import me.stella.common.OphanimLoader;
import me.stella.common.injectors.annotations.Platform;
import me.stella.common.platform.ServerPlatform;
import me.stella.common.scheduler.TaskDispatcher;

import java.lang.reflect.Modifier;
import java.util.Objects;

public class TaskDispatcherLocator {

    @SuppressWarnings("unchecked")
    public static TaskDispatcher findDispatcher(ServerPlatform platform) throws Exception {
        ClassPath path = ClassPath.from(OphanimLoader.class.getClassLoader());
        for(ClassPath.ClassInfo clazzInfo: path.getAllClasses()) {
            Class<?> clazz = clazzInfo.getClass();
            if(TaskDispatcher.class.isAssignableFrom(clazz)
                    && !clazz.isInterface()
                    && Modifier.isAbstract(clazz.getModifiers())
                    && clazz.isAnnotationPresent(Platform.class)) {
                Platform clazzPlatform = clazz.getAnnotation(Platform.class);
                if(Objects.equals(clazzPlatform.platform(), platform))
                    return ((Class<? extends TaskDispatcher>)clazz).getConstructor().newInstance();
            }
        }
        return null;
    }

}
