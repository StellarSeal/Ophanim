package me.stella.common.injectors.weave.annotation;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@java.lang.annotation.Target({})
public @interface Opcode {
    String keyword() default "";

    int opcode() default -1;

    int ordinal() default 0;
}
