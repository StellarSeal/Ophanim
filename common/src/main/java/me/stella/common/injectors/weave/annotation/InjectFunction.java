package me.stella.common.injectors.weave.annotation;

import me.stella.common.injectors.weave.annotation.values.InjectionMode;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@java.lang.annotation.Target(ElementType.TYPE)
public @interface InjectFunction {
    MethodTarget method();

    At at();

    InjectionMode inject() default InjectionMode.BEFORE_AND_AFTER;

    int ordinal() default 0;

    boolean requireUnique() default true;
}
