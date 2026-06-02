package me.stella.common.injectors.weave.annotation;

import me.stella.common.injectors.weave.annotation.values.SmartPolicy;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@java.lang.annotation.Target({})
public @interface Target {
    Class<?> value() default void.class;

    String internalName() default "";

    boolean smart() default false;

    SmartPolicy smartPolicy() default SmartPolicy.API_IMPLEMENTATION;
}
