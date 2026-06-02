package me.stella.common.injectors.weave.annotation;

import me.stella.common.injectors.weave.annotation.values.InvokeKind;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@java.lang.annotation.Target({})
public @interface Invocation {
    Class<?> owner() default void.class;

    String ownerInternalName() default "";

    String name() default "";

    Class<?> returnType() default void.class;

    Class<?>[] parameterTypes() default {};

    String descriptor() default "";

    InvokeKind invokeKind() default InvokeKind.ANY;
}
