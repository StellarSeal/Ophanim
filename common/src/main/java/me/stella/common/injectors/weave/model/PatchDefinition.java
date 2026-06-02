package me.stella.common.injectors.weave.model;

import me.stella.common.injectors.weave.annotation.values.PatchMode;

public record PatchDefinition(
        String id,
        PatchMode mode,
        TargetSelector target,
        int priority,
        boolean required,
        Class<?> patchClass,
        String patchInternalName,
        ClassForkDefinition classFork,
        FunctionInjectionDefinition functionInjection
) {

    public boolean isClassFork() {
        return mode == PatchMode.CLASS_FORK;
    }

    public boolean isFunctionInjection() {
        return mode == PatchMode.FUNCTION_INJECTION;
    }
}
