package me.stella.common.injectors.weave.annotation;

import me.stella.common.injectors.weave.annotation.values.StatementKind;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;

@Retention(RetentionPolicy.RUNTIME)
@java.lang.annotation.Target({})
public @interface At {
    StatementKind kind();

    Invocation invocation() default @Invocation();

    Declaration declaration() default @Declaration();

    Opcode opcode() default @Opcode();
}
