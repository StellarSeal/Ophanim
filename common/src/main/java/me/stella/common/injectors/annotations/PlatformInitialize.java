package me.stella.common.injectors.annotations;

import me.stella.common.injectors.providers.PlatformProvider;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface PlatformInitialize {
    Class<? extends PlatformProvider> provider();
}
