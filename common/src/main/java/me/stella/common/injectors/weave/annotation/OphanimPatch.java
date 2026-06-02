package me.stella.common.injectors.weave.annotation;

import me.stella.common.injectors.weave.annotation.values.PatchMode;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@java.lang.annotation.Target(ElementType.TYPE)
public @interface OphanimPatch {
    String id();

    PatchMode mode();

    Target target();

    int priority() default 1000;

    boolean required() default false;
}
