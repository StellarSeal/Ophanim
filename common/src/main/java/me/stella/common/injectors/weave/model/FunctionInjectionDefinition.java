package me.stella.common.injectors.weave.model;

import me.stella.common.injectors.weave.annotation.values.InjectionMode;

public record FunctionInjectionDefinition(
        Class<?> patchClass,
        String patchInternalName,
        MethodSelector method,
        StatementSelector statement,
        InjectionMode injectionMode,
        int ordinal,
        boolean requireUnique,
        HookMethod before,
        HookMethod after
) {

    public boolean hasBefore() {
        return injectionMode == InjectionMode.BEFORE || injectionMode == InjectionMode.BEFORE_AND_AFTER;
    }

    public boolean hasAfter() {
        return injectionMode == InjectionMode.AFTER || injectionMode == InjectionMode.BEFORE_AND_AFTER;
    }
}
