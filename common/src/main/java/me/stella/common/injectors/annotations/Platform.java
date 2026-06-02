package me.stella.common.injectors.annotations;

import me.stella.common.platform.ServerPlatform;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Platform {
    ServerPlatform platform();
}
