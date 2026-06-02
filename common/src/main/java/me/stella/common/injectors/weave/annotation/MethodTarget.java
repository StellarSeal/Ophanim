package me.stella.common.injectors.weave.annotation;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@java.lang.annotation.Target({})
public @interface MethodTarget {
    String name();

    Class<?> returnType() default void.class;

    Class<?>[] parameterTypes() default {};

    String descriptor() default "";
}
