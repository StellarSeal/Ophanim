package me.stella.common.injectors.weave.annotation;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@java.lang.annotation.Target({})
public @interface Declaration {
    Class<?> type() default void.class;

    String descriptor() default "";

    int localOrdinal() default -1;

    String debugName() default "";
}
